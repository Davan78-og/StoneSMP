package me.stonesmp;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;

final class Dungeons implements CommandExecutor, Listener {

    enum Boss {
        BUTCHER("The Butcher", EntityType.VINDICATOR, 300, 2, Material.NETHERITE_AXE, Material.NETHER_BRICKS),
        GIANT("Frozen Giant", EntityType.HUSK, 400, 3, null, Material.PACKED_ICE),
        KNIGHT("Flame Knight", EntityType.WITHER_SKELETON, 350, 1.5, Material.GOLDEN_SWORD, Material.BLACKSTONE),
        WITCH("Frost Witch", EntityType.STRAY, 300, 1.3, Material.BOW, Material.BLUE_ICE),
        PHANTOM("Phantom King", EntityType.HUSK, 600, 1.5, Material.NETHERITE_SWORD, Material.OBSIDIAN),
        GOD("The God", EntityType.WITHER_SKELETON, 1300, 3.5, Material.NETHERITE_SWORD, Material.DEEPSLATE_TILES);

        final String title; final EntityType type; final double health, scale; final Material weapon, wall;
        Boss(String t, EntityType type, double health, double scale, Material weapon, Material wall) {
            this.title = t; this.type = type; this.health = health; this.scale = scale; this.weapon = weapon; this.wall = wall;
        }
    }

    private final StoneSMP plugin;
    private final NamespacedKey bossKey, shardKey;
    private final Map<Boss, LivingEntity> alive = new EnumMap<>(Boss.class);
    private int seconds;

    Dungeons(StoneSMP plugin) {
        this.plugin = plugin;
        bossKey = new NamespacedKey(plugin, "boss");
        shardKey = new NamespacedKey(plugin, "shard");
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 20, 20);
    }

    void clear() { alive.values().forEach(Entity::remove); alive.clear(); }

    private Location center(Boss b) { return plugin.getConfig().getLocation("dungeons." + b.name()); }

    private void tick() {
        seconds++;
        alive.values().removeIf(e -> !e.isValid());
        for (Boss b : Boss.values()) {
            LivingEntity e = alive.get(b);
            if (e != null) { if (seconds % 4 == 0) attack(b, e); continue; }
            Location c = center(b);
            // lesser bosses wake when someone walks in; the God only wakes from the door
            if (b == Boss.GOD || c == null || c.getWorld() == null
                    || System.currentTimeMillis() < plugin.getConfig().getLong("ready." + b.name())) continue;
            if (!c.getNearbyPlayers(7).isEmpty()) spawn(b, c);
        }
    }

    private LivingEntity spawn(Boss b, Location at) {
        LivingEntity e = (LivingEntity) at.getWorld().spawnEntity(at, b.type);
        e.setPersistent(false);
        e.setRemoveWhenFarAway(false);
        e.getPersistentDataContainer().set(bossKey, PersistentDataType.STRING, b.name());
        // Minecraft caps health at 1024, so bigger bosses take scaled-down damage instead
        set(e, Attribute.MAX_HEALTH, Math.min(b.health, 1000));
        e.setHealth(Math.min(b.health, 1000));
        set(e, Attribute.SCALE, b.scale);
        set(e, Attribute.ATTACK_DAMAGE, b == Boss.GOD ? 14 : 9);
        if (b == Boss.PHANTOM) set(e, Attribute.MOVEMENT_SPEED, 0.45);
        if (b.weapon != null) e.getEquipment().setItemInMainHand(new ItemStack(b.weapon));
        e.getEquipment().setItemInMainHandDropChance(0);
        e.customName(Component.text(b.title, NamedTextColor.RED));
        e.setCustomNameVisible(true);
        alive.put(b, e);
        return e;
    }

    private void set(LivingEntity e, Attribute a, double v) {
        if (e.getAttribute(a) != null) e.getAttribute(a).setBaseValue(v);
    }

    private void attack(Boss b, LivingEntity e) {
        Player t = e.getLocation().getNearbyPlayers(20).stream()
                .filter(p -> p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE)
                .min(Comparator.comparingDouble(p -> p.getLocation().distanceSquared(e.getLocation()))).orElse(null);
        if (t == null) return;
        if (e instanceof Mob m) m.setTarget(t);
        switch (b) {
            case BUTCHER -> { // leaping axe
                Vector v = t.getLocation().toVector().subtract(e.getLocation().toVector());
                if (v.lengthSquared() > 1) e.setVelocity(v.normalize().multiply(1.2).setY(0.5));
            }
            case GIANT -> slam(e, 1.0, 6);
            case KNIGHT -> fire(e, t);
            case WITCH -> { t.setVelocity(new Vector(0, 1.2, 0)); freeze(t); }
            case PHANTOM -> blink(e, t);
            case GOD -> {
                switch (ThreadLocalRandom.current().nextInt(6)) {
                    case 0 -> blink(e, t);                                   // space
                    case 1 -> heal(e, 40);                                   // time
                    case 2 -> slam(e, 1.4, 9);                               // power
                    case 3 -> {                                              // mind
                        Location a = e.getLocation(), c = t.getLocation();
                        e.teleport(c); t.teleport(a);
                    }
                    case 4 -> e.addPotionEffect(new org.bukkit.potion.PotionEffect(
                            org.bukkit.potion.PotionEffectType.INVISIBILITY, 60, 0));  // reality
                    default -> { t.damage(6, e); heal(e, 20); }              // soul
                }
                if (seconds % 20 == 0) heal(e, 30);
            }
        }
    }

    private void heal(LivingEntity e, double amount) {
        e.setHealth(Math.min(e.getHealth() + amount, e.getAttribute(Attribute.MAX_HEALTH).getValue()));
    }

    private void slam(LivingEntity e, double lift, double radius) {
        for (Player p : e.getLocation().getNearbyPlayers(radius)) {
            p.damage(6, e);
            p.setVelocity(new Vector(0, lift, 0));
        }
    }

    private void fire(LivingEntity e, Player t) {
        Vector v = t.getEyeLocation().toVector().subtract(e.getEyeLocation().toVector()).normalize();
        SmallFireball f = e.launchProjectile(SmallFireball.class, v);
        f.setIsIncendiary(false);
    }

    private void freeze(Player t) {
        t.setFreezeTicks(t.getMaxFreezeTicks() + 100);
        t.damage(5);
    }

    private void blink(LivingEntity e, Player t) {
        e.teleport(t.getLocation().subtract(t.getLocation().getDirection().setY(0).multiply(0.5)));
    }

    @EventHandler
    public void onDamage(EntityDamageEvent e) {
        String id = e.getEntity().getPersistentDataContainer().get(bossKey, PersistentDataType.STRING);
        if (id == null) return;
        Boss b = Boss.valueOf(id);
        if (e.getCause() == EntityDamageEvent.DamageCause.SUFFOCATION) e.setCancelled(true);
        else if (b.health > 1000) e.setDamage(e.getDamage() * 1000 / b.health);
    }

    @EventHandler
    public void onDeath(EntityDeathEvent e) {
        String id = e.getEntity().getPersistentDataContainer().get(bossKey, PersistentDataType.STRING);
        if (id == null) return;
        Boss b = Boss.valueOf(id);
        alive.remove(b);
        e.getDrops().clear();
        e.getDrops().add(b == Boss.GOD ? plugin.godStone() : shard(b));
        // Boss and Relic are listed in the same order
        e.getDrops().add(plugin.items.create(Items.Relic.values()[b.ordinal()]));
        plugin.getConfig().set("ready." + b.name(), System.currentTimeMillis() + 30 * 60_000L);
        plugin.saveConfig();
        plugin.getServer().broadcast(Component.text(b.title + " has been slain!", NamedTextColor.GOLD));
    }

    private ItemStack shard(Boss b) {
        ItemStack i = new ItemStack(Material.PRISMARINE_SHARD);
        ItemMeta m = i.getItemMeta();
        m.displayName(Component.text("Shard of " + b.title, NamedTextColor.AQUA));
        m.setEnchantmentGlintOverride(true);
        m.getPersistentDataContainer().set(shardKey, PersistentDataType.STRING, b.name());
        i.setItemMeta(m);
        return i;
    }

    @EventHandler // right-click the God's door (lodestone) with each shard
    public void onDoor(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || !isDoor(e.getClickedBlock().getLocation())) return;
        ItemStack i = e.getItem();
        if (i == null || !i.hasItemMeta()) return;
        String id = i.getItemMeta().getPersistentDataContainer().get(shardKey, PersistentDataType.STRING);
        if (id == null) return;
        e.setCancelled(true);
        if (alive.containsKey(Boss.GOD)) return;
        List<String> placed = plugin.getConfig().getStringList("shards");
        if (placed.contains(id)) { e.getPlayer().sendMessage("That shard is already in the door."); return; }
        placed.add(id);
        i.setAmount(i.getAmount() - 1);
        plugin.getServer().broadcast(Component.text("A shard was placed (" + placed.size() + "/5)", NamedTextColor.AQUA));
        if (placed.size() == 5) { placed.clear(); rise(); }
        plugin.getConfig().set("shards", placed);
        plugin.saveConfig();
    }

    private void rise() {
        Location c = center(Boss.GOD).clone().add(0, 0, 5);
        LivingEntity god = spawn(Boss.GOD, c.clone().subtract(0, 7, 0));
        god.setAI(false);
        plugin.getServer().broadcast(Component.text("THE GOD AWAKENS", NamedTextColor.DARK_RED));
        for (int i = 1; i <= 70; i++) {
            int step = i;
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                god.teleport(c.clone().subtract(0, 7 - step * 0.1, 0));
                c.getWorld().spawnParticle(Particle.EXPLOSION, c, 2, 2, 0.2, 2);
                if (step == 70) god.setAI(true);
            }, i);
        }
    }

    private boolean isDoor(Location l) {
        Location c = center(Boss.GOD);
        return c != null && l.getBlock().equals(c.getBlock());
    }

    @EventHandler
    public void onBreak(BlockBreakEvent e) {
        if (isDoor(e.getBlock().getLocation())) e.setCancelled(true);
    }

    private void build(Boss b, Location at) {
        int r = b == Boss.GOD ? 12 : 9, h = b == Boss.GOD ? 12 : 8;
        for (int x = -r; x <= r; x++)
            for (int z = -r; z <= r; z++)
                for (int y = -1; y <= h; y++) {
                    boolean wall = Math.abs(x) == r || Math.abs(z) == r;
                    boolean door = z == -r && Math.abs(x) <= 1 && y >= 0 && y <= 3;
                    Material m = (y == -1 || y == h || (wall && !door)) ? b.wall : Material.AIR;
                    if (y == -1 && x % 4 == 0 && z % 4 == 0) m = Material.SEA_LANTERN;
                    at.clone().add(x, y, z).getBlock().setType(m, false);
                }
        if (b == Boss.GOD) at.getBlock().setType(Material.LODESTONE);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length != 2) return false;
        Boss b;
        try { b = Boss.valueOf(args[1].toUpperCase()); }
        catch (IllegalArgumentException ex) { return false; }
        if (args[0].equalsIgnoreCase("build") && sender instanceof Player p) {
            Location at = p.getLocation().getBlock().getLocation().add(0.5, 0, 0.5);
            build(b, at);
            if (b == Boss.GOD) p.teleport(at.clone().add(0, 0, -3));
            plugin.getConfig().set("dungeons." + b.name(), at);
            plugin.saveConfig();
            sender.sendMessage(b.title + " dungeon built.");
        } else if (args[0].equalsIgnoreCase("locate")) {
            Location c = center(b);
            sender.sendMessage(c == null || c.getWorld() == null ? "Not built yet."
                    : b.title + ": " + c.getBlockX() + " " + c.getBlockY() + " " + c.getBlockZ() + " in " + c.getWorld().getName());
        } else return false;
        return true;
    }
}
