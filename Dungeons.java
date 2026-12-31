package me.kinetix.dungeons;

import me.kinetix.stones.KinetixStones;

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
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

public final class Dungeons implements CommandExecutor, Listener {

    enum Boss {
        BUTCHER("The Butcher", EntityType.VINDICATOR, 300, 2, Material.NETHERITE_AXE, Material.NETHER_BRICKS),
        GIANT("Frozen Giant", EntityType.HUSK, 400, 3, null, Material.PACKED_ICE),
        KNIGHT("Flame Knight", EntityType.WITHER_SKELETON, 350, 1.5, Material.GOLDEN_SWORD, Material.BLACKSTONE),
        WITCH("Frost Witch", EntityType.STRAY, 300, 1.3, Material.BOW, Material.BLUE_ICE),
        PHANTOM("Phantom King", EntityType.HUSK, 600, 1.5, Material.NETHERITE_SWORD, Material.OBSIDIAN),
        GOD("THE GOD", EntityType.WITHER_SKELETON, 1300, 3.5, Material.NETHERITE_SWORD, Material.DEEPSLATE_TILES);

        final String title; final EntityType type; final double health, scale; final Material weapon, wall;
        Boss(String t, EntityType type, double health, double scale, Material weapon, Material wall) {
            this.title = t; this.type = type; this.health = health; this.scale = scale; this.weapon = weapon; this.wall = wall;
        }
    }

    private final KinetixStones plugin;
    private final NamespacedKey bossKey, heartKey, dungeonKey, captiveKey;
    private final Map<Boss, LivingEntity> alive = new EnumMap<>(Boss.class);
    private final Map<UUID, Boss> lastDungeon = new HashMap<>();
    private int seconds;

    public Dungeons(KinetixStones plugin) {
        this.plugin = plugin;
        bossKey = new NamespacedKey(plugin, "boss");
        heartKey = new NamespacedKey(plugin, "heart_piece");
        dungeonKey = new NamespacedKey(plugin, "dungeon_key");
        captiveKey = new NamespacedKey(plugin, "captured_dungeon_mob");
        for (World world : Bukkit.getWorlds()) for (Entity entity : world.getEntities()) {
            if (entity instanceof LivingEntity living) {
                String saved = living.getPersistentDataContainer().get(bossKey, PersistentDataType.STRING);
                if (saved != null) {
                    try { alive.put(Boss.valueOf(saved), living); } catch (IllegalArgumentException ignored) { }
                }
            }
        }
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::tick, 20, 20);
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::tickBossAuras, 0, 3);
    }

    // Persistent boss entities are left in the world on shutdown and reattached on startup.
    public void clear() { alive.clear(); }
    private Location center(Boss b) { return plugin.getConfig().getLocation("dungeons." + b.name()); }

    private void tickBossAuras() {
        for (Map.Entry<Boss, LivingEntity> entry : alive.entrySet()) {
            Boss boss = entry.getKey();
            LivingEntity entity = entry.getValue();
            if (entity == null || !entity.isValid() || entity.isDead()) continue;
            Location base = entity.getLocation().add(0, .15, 0);
            long tick = entity.getWorld().getGameTime();
            Particle particle = switch (boss) {
                case BUTCHER -> Particle.DAMAGE_INDICATOR;
                case GIANT -> Particle.SNOWFLAKE;
                case KNIGHT -> Particle.FLAME;
                case WITCH -> Particle.SNOWFLAKE;
                case PHANTOM -> Particle.REVERSE_PORTAL;
                case GOD -> Particle.SOUL_FIRE_FLAME;
            };
            for (int i = 0; i < (boss == Boss.GOD ? 14 : 9); i++) {
                double angle = tick * .09 + (Math.PI * 2 * i / (boss == Boss.GOD ? 14.0 : 9.0));
                double radius = boss == Boss.GOD ? 1.15 : .72;
                Location point = base.clone().add(Math.cos(angle) * radius, .35 + Math.sin(tick * .12 + i) * .65,
                        Math.sin(angle) * radius);
                entity.getWorld().spawnParticle(particle, point, 1, .02, .02, .02, .01);
            }
            if (tick % 12 == 0) {
                entity.getWorld().spawnParticle(Particle.END_ROD, base.clone().add(0, 1.5, 0),
                        boss == Boss.GOD ? 5 : 2, .35, .55, .35, .015);
            }
        }
    }

    private void bossBurst(LivingEntity e, Particle particle, int count, double spread) {
        Location at = e.getLocation().add(0, 1, 0);
        e.getWorld().spawnParticle(particle, at, count, spread, spread, spread, .08);
        e.getWorld().spawnParticle(Particle.END_ROD, at, Math.max(4, count / 5), spread * .7, spread, spread * .7, .025);
    }

    private void tick() {
        seconds++;
        alive.values().removeIf(e -> !e.isValid());
        for (Boss b : Boss.values()) {
            LivingEntity e = alive.get(b);
            if (e != null) { if (seconds % (b == Boss.GOD ? 3 : 4) == 0) attack(b, e); continue; }
            Location c = center(b);
            if (b == Boss.GOD || c == null || c.getWorld() == null
                    || !plugin.getConfig().getBoolean("unlocked." + b.name(), false)
                    || System.currentTimeMillis() < plugin.getConfig().getLong("ready." + b.name())) continue;
            if (!c.getNearbyPlayers(12).isEmpty()) spawn(b, c);
        }
    }

    private LivingEntity spawn(Boss b, Location at) {
        LivingEntity e = (LivingEntity) at.getWorld().spawnEntity(at, b.type);
        e.setPersistent(true);
        e.setRemoveWhenFarAway(false);
        e.getPersistentDataContainer().set(bossKey, PersistentDataType.STRING, b.name());
        set(e, Attribute.MAX_HEALTH, Math.min(b.health, 1000));
        e.setHealth(Math.min(b.health, 1000));
        set(e, Attribute.SCALE, b.scale);
        set(e, Attribute.ATTACK_DAMAGE, b == Boss.GOD ? 18 : 10);
        set(e, Attribute.MOVEMENT_SPEED, b == Boss.PHANTOM ? 0.42 : b == Boss.GOD ? 0.34 : 0.28);
        if (b.weapon != null) e.getEquipment().setItemInMainHand(new ItemStack(b.weapon));
        e.getEquipment().setHelmet(new ItemStack(b == Boss.GOD ? Material.NETHERITE_HELMET : Material.IRON_HELMET));
        e.getEquipment().setChestplate(new ItemStack(Material.NETHERITE_CHESTPLATE));
        e.getEquipment().setLeggings(new ItemStack(Material.NETHERITE_LEGGINGS));
        e.getEquipment().setBoots(new ItemStack(Material.NETHERITE_BOOTS));
        e.getEquipment().setItemInMainHandDropChance(0);
        e.getEquipment().setHelmetDropChance(0); e.getEquipment().setChestplateDropChance(0);
        e.getEquipment().setLeggingsDropChance(0); e.getEquipment().setBootsDropChance(0);
        e.customName(Component.text(b.title, b == Boss.GOD ? NamedTextColor.DARK_RED : NamedTextColor.RED));
        e.setCustomNameVisible(true);
        alive.put(b, e);
        Particle arrival = switch (b) {
            case BUTCHER -> Particle.DAMAGE_INDICATOR;
            case GIANT, WITCH -> Particle.SNOWFLAKE;
            case KNIGHT -> Particle.FLAME;
            case PHANTOM -> Particle.REVERSE_PORTAL;
            case GOD -> Particle.SOUL_FIRE_FLAME;
        };
        bossBurst(e, arrival, b == Boss.GOD ? 150 : 75, b == Boss.GOD ? 1.8 : 1.0);
        e.getWorld().playSound(e.getLocation(), Sound.ENTITY_WITHER_SPAWN, b == Boss.GOD ? 1.5f : .8f, b == Boss.GOD ? .65f : 1.15f);
        return e;
    }

    private void set(LivingEntity e, Attribute a, double v) {
        if (e.getAttribute(a) != null) e.getAttribute(a).setBaseValue(v);
    }

    private void attack(Boss b, LivingEntity e) {
        Player t = e.getLocation().getNearbyPlayers(b == Boss.GOD ? 32 : 22).stream()
                .filter(p -> p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE)
                .min(Comparator.comparingDouble(p -> p.getLocation().distanceSquared(e.getLocation()))).orElse(null);
        if (t == null) return;
        if (e instanceof Mob m) m.setTarget(t);
        Particle warning = switch (b) {
            case BUTCHER -> Particle.CRIT;
            case GIANT, WITCH -> Particle.SNOWFLAKE;
            case KNIGHT -> Particle.FLAME;
            case PHANTOM -> Particle.REVERSE_PORTAL;
            case GOD -> Particle.SOUL;
        };
        bossBurst(e, warning, b == Boss.GOD ? 35 : 16, .45);
        switch (b) {
            case BUTCHER -> {
                Vector v = t.getLocation().toVector().subtract(e.getLocation().toVector());
                if (v.lengthSquared() > 1) e.setVelocity(v.normalize().multiply(1.25).setY(0.55));
                bossBurst(e, Particle.DAMAGE_INDICATOR, 24, .5);
            }
            case GIANT -> { bossBurst(e, Particle.SNOWFLAKE, 65, 1.1); slam(e, 1.05, 7); }
            case KNIGHT -> { bossBurst(e, Particle.FLAME, 32, .45); fire(e, t); }
            case WITCH -> { bossBurst(e, Particle.SNOWFLAKE, 55, .8); t.setVelocity(new Vector(0, 1.15, 0)); freeze(t); }
            case PHANTOM -> { bossBurst(e, Particle.REVERSE_PORTAL, 55, .8); blinkBehind(e, t); strikeAndLaunch(e, t, 1.7); }
            case GOD -> {
                bossBurst(e, Particle.SOUL_FIRE_FLAME, 70, 1.0);
                e.getWorld().playSound(e.getLocation(), Sound.BLOCK_BEACON_ACTIVATE, 1.3f, .55f);
                switch (ThreadLocalRandom.current().nextInt(6)) {
                    case 0 -> { // Space: lock on, teleport behind, strike, launch 10-15 blocks
                        blinkBehind(e, t);
                        strikeAndLaunch(e, t, 2.15 + ThreadLocalRandom.current().nextDouble(0.35));
                    }
                    case 1 -> { heal(e, 42); t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 45, 1)); }
                    case 2 -> slam(e, 1.5, 10);
                    case 3 -> { // Mind: disorient and scramble hotbar
                        t.addPotionEffect(new PotionEffect(PotionEffectType.NAUSEA, 80, 0));
                        t.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, 50, 0));
                        List<ItemStack> hotbar = new ArrayList<>();
                        for (int slot = 0; slot < 9; slot++) hotbar.add(t.getInventory().getItem(slot));
                        Collections.shuffle(hotbar);
                        for (int slot = 0; slot < 9; slot++) t.getInventory().setItem(slot, hotbar.get(slot));
                    }
                    case 4 -> { // Reality: vanish and leave a false image
                        e.addPotionEffect(new PotionEffect(PotionEffectType.INVISIBILITY, 50, 0));
                        e.getWorld().spawnParticle(Particle.PORTAL, e.getLocation(), 100, 1.2, 1.3, 1.2, .4);
                        ArmorStand decoy = e.getWorld().spawn(e.getLocation(), ArmorStand.class, stand -> {
                            stand.setArms(true); stand.setInvisible(false); stand.setSmall(false);
                            stand.customName(Component.text("THE GOD", NamedTextColor.DARK_RED));
                            stand.setCustomNameVisible(true);
                            stand.getEquipment().setHelmet(new ItemStack(Material.NETHERITE_HELMET));
                            stand.getEquipment().setChestplate(new ItemStack(Material.NETHERITE_CHESTPLATE));
                        });
                        plugin.getServer().getScheduler().runTaskLater(plugin, decoy::remove, 50);
                    }
                    default -> { t.damage(7, e); heal(e, 22); }
                }
                if (seconds % 18 == 0) heal(e, 28);
                if (e.getHealth() < e.getAttribute(Attribute.MAX_HEALTH).getValue() * .35 && seconds % 8 == 0)
                    slam(e, 1.7, 12);
            }
        }
    }

    private void blinkBehind(LivingEntity e, Player t) {
        Location behind = t.getLocation().clone().subtract(t.getLocation().getDirection().setY(0).normalize().multiply(1.25));
        behind.setYaw(t.getLocation().getYaw());
        if (behind.getBlock().isPassable() && behind.clone().add(0, 1, 0).getBlock().isPassable()) e.teleport(behind);
        else e.teleport(t.getLocation());
        e.getWorld().spawnParticle(Particle.REVERSE_PORTAL, e.getLocation().add(0, 1, 0), 55, .7, 1, .7, .15);
        e.getWorld().playSound(e.getLocation(), Sound.ENTITY_ENDERMAN_TELEPORT, 1.4f, .65f);
    }

    private void strikeAndLaunch(LivingEntity e, Player t, double power) {
        t.damage(10, e);
        Vector away = t.getLocation().toVector().subtract(e.getLocation().toVector()).setY(0).normalize();
        if (away.lengthSquared() < .01) away = t.getLocation().getDirection().setY(0).normalize();
        t.setVelocity(away.multiply(power).setY(.65));
        t.getWorld().spawnParticle(Particle.CRIT, t.getLocation().add(0, 1, 0), 35, .6, .7, .6, .25);
        t.getWorld().playSound(t.getLocation(), Sound.ENTITY_PLAYER_ATTACK_KNOCKBACK, 1.5f, .55f);
    }

    private void heal(LivingEntity e, double amount) {
        e.setHealth(Math.min(e.getHealth() + amount, e.getAttribute(Attribute.MAX_HEALTH).getValue()));
    }
    private void slam(LivingEntity e, double lift, double radius) {
        e.getWorld().spawnParticle(Particle.EXPLOSION, e.getLocation(), 2, 1, .2, 1, .1);
        e.getWorld().spawnParticle(Particle.CLOUD, e.getLocation(), 45, radius / 5, .15, radius / 5, .12);
        e.getWorld().spawnParticle(Particle.CRIT, e.getLocation().add(0, .2, 0), 55, radius / 4, .2, radius / 4, .22);
        for (Player p : e.getLocation().getNearbyPlayers(radius)) {
            p.damage(7, e);
            Vector away = p.getLocation().toVector().subtract(e.getLocation().toVector()).setY(0).normalize();
            p.setVelocity(away.multiply(.75).setY(lift));
        }
    }
    private void fire(LivingEntity e, Player t) {
        Vector v = t.getEyeLocation().toVector().subtract(e.getEyeLocation().toVector()).normalize();
        SmallFireball f = e.launchProjectile(SmallFireball.class, v);
        f.setIsIncendiary(false);
    }
    private void freeze(Player t) { t.setFreezeTicks(t.getMaxFreezeTicks() + 100); t.damage(5); }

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
        Particle deathParticle = b == Boss.GOD ? Particle.SOUL_FIRE_FLAME : b == Boss.GIANT || b == Boss.WITCH
                ? Particle.SNOWFLAKE : b == Boss.KNIGHT ? Particle.FLAME : Particle.TOTEM_OF_UNDYING;
        e.getWorld().spawnParticle(deathParticle, e.getLocation().add(0, 1, 0), b == Boss.GOD ? 220 : 100, 1.3, 1.5, 1.3, .16);
        e.getWorld().spawnParticle(Particle.FIREWORK, e.getLocation().add(0, 1, 0), 55, .8, 1, .8, .18);
        e.getWorld().playSound(e.getLocation(), Sound.UI_TOAST_CHALLENGE_COMPLETE, 1.4f, .75f);
        e.getDrops().clear();
        if (b == Boss.GOD) {
            e.getDrops().add(plugin.godStone());
            e.getDrops().add(plugin.relicItem(5));
        } else {
            if (!plugin.getConfig().getBoolean("heart_piece_dropped." + b.name(), false)) {
                e.getDrops().add(heartPiece(b));
                plugin.getConfig().set("heart_piece_dropped." + b.name(), true);
            }
            e.getDrops().add(plugin.relicItem(b.ordinal()));
        }
        plugin.getConfig().set("ready." + b.name(), System.currentTimeMillis() + 30 * 60_000L);
        plugin.saveConfig();
        plugin.getServer().broadcast(Component.text(b.title + " has been defeated!", NamedTextColor.GOLD));
    }

    private ItemStack heartPiece(Boss b) {
        ItemStack i = new ItemStack(Material.HEART_OF_THE_SEA);
        ItemMeta m = i.getItemMeta();
        String[] names = {"Blood Heart", "Frozen Heart", "Ember Heart", "Crystal Heart", "Void Heart"};
        m.displayName(Component.text(names[b.ordinal()] + " Piece", NamedTextColor.LIGHT_PURPLE));
        m.lore(List.of(Component.text("A fragment required to awaken THE GOD")));
        m.setCustomModelData(301 + b.ordinal());
        m.setEnchantmentGlintOverride(true);
        m.getPersistentDataContainer().set(heartKey, PersistentDataType.STRING, b.name());
        i.setItemMeta(m);
        return i;
    }

    private ItemStack masterKey() {
        ItemStack i = new ItemStack(Material.TRIPWIRE_HOOK);
        ItemMeta m = i.getItemMeta();
        m.displayName(Component.text("Dungeon Master Key", NamedTextColor.GOLD));
        m.lore(List.of(Component.text("Operator-only: unlocks the dungeon you click")));
        m.setCustomModelData(401);
        m.setEnchantmentGlintOverride(true);
        m.getPersistentDataContainer().set(dungeonKey, PersistentDataType.BYTE, (byte) 1);
        i.setItemMeta(m);
        return i;
    }

    @EventHandler
    public void onDoor(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.getClickedBlock() == null) return;
        ItemStack i = e.getItem();
        if (i == null || !i.hasItemMeta()) return;
        Location clicked = e.getClickedBlock().getLocation();
        if (i.getItemMeta().getPersistentDataContainer().has(dungeonKey)) {
            e.setCancelled(true);
            if (!e.getPlayer().isOp()) { e.getPlayer().sendMessage(Component.text("Only an operator can use the Dungeon Master Key.", NamedTextColor.RED)); return; }
            Boss b = nearestEntrance(clicked);
            if (b == null) { e.getPlayer().sendMessage("This key must be used at a built dungeon entrance."); return; }
            plugin.getConfig().set("unlocked." + b.name(), true);
            plugin.saveConfig();
            plugin.getServer().broadcast(Component.text("DUNGEON UNSEALED: " + b.title + " — everyone may enter!", NamedTextColor.LIGHT_PURPLE));
            clicked.getWorld().playSound(clicked, Sound.BLOCK_BEACON_ACTIVATE, 2, .7f);
            clicked.getWorld().spawnParticle(Particle.END_ROD, clicked.clone().add(.5, 1, .5), 90, 1, 1.5, 1, .08);
            i.setAmount(i.getAmount() - 1);
            return;
        }
        if (!isGodAltar(clicked)) return;
        String id = i.getItemMeta().getPersistentDataContainer().get(heartKey, PersistentDataType.STRING);
        if (id == null) return;
        e.setCancelled(true);
        if (alive.containsKey(Boss.GOD)) return;
        List<String> placed = plugin.getConfig().getStringList("heart_pieces");
        if (placed.contains(id)) { e.getPlayer().sendMessage("That Heart Piece has already been placed."); return; }
        placed.add(id);
        i.setAmount(i.getAmount() - 1);
        plugin.getServer().broadcast(Component.text("A Heart Piece was placed at the altar (" + placed.size() + "/5)", NamedTextColor.LIGHT_PURPLE));
        if (placed.size() == 5) { placed.clear(); rise(); }
        plugin.getConfig().set("heart_pieces", placed);
        plugin.saveConfig();
    }

    private Boss nearestEntrance(Location l) {
        for (Boss b : Boss.values()) {
            Location c = center(b);
            if (c == null || c.getWorld() == null || !c.getWorld().equals(l.getWorld())) continue;
            Location entrance = c.clone().add(0, 0, -60);
            if (entrance.distanceSquared(l) <= 16) return b;
        }
        return null;
    }
    private boolean isGodAltar(Location l) {
        Location c = center(Boss.GOD);
        return c != null && c.getWorld() != null && c.getWorld().equals(l.getWorld()) && c.distanceSquared(l) <= 4;
    }

    private void rise() {
        Location c = center(Boss.GOD).clone().add(0, 0, 5);
        LivingEntity god = spawn(Boss.GOD, c.clone().subtract(0, 9, 0));
        god.setAI(false);
        plugin.getServer().broadcast(Component.text("THE FIVE HEART PIECES HAVE UNITED... THE GOD AWAKENS!", NamedTextColor.DARK_RED));
        c.getWorld().playSound(c, Sound.ENTITY_WITHER_SPAWN, 3, .55f);
        for (int i = 1; i <= 90; i++) {
            int step = i;
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                god.teleport(c.clone().subtract(0, 9 - step * .1, 0));
                c.getWorld().spawnParticle(Particle.REVERSE_PORTAL, c, 35, 2.5, .3, 2.5, .12);
                if (step == 90) god.setAI(true);
            }, i);
        }
    }

    private void build(Boss b, Location at) {
        int r = b == Boss.GOD ? 18 : 14, h = b == Boss.GOD ? 14 : 10;
        // Main boss arena.
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) for (int y = -1; y <= h; y++) {
            boolean wall = Math.abs(x) == r || Math.abs(z) == r;
            boolean door = z == -r && Math.abs(x) <= 2 && y >= 0 && y <= 4;
            Material m = (y == -1 || y == h || (wall && !door)) ? b.wall : Material.AIR;
            if (y == -1 && x % 5 == 0 && z % 5 == 0) m = Material.SEA_LANTERN;
            at.clone().add(x, y, z).getBlock().setType(m, false);
        }
        if (b == Boss.GOD) at.getBlock().setType(Material.LODESTONE);
        // A long approach corridor with three chambers and side rooms.
        Material trim = b.wall;
        for (int z = -60; z < -r; z++) {
            for (int x = -5; x <= 5; x++) {
                at.clone().add(x, -1, z).getBlock().setType(trim, false);
                at.clone().add(x, 7, z).getBlock().setType(trim, false);
                if (Math.abs(x) == 5) for (int y = 0; y < 7; y++) at.clone().add(x, y, z).getBlock().setType(trim, false);
            }
            if (z % 8 == 0) {
                at.clone().add(-4, 2, z).getBlock().setType(Material.SOUL_LANTERN, false);
                at.clone().add(4, 2, z).getBlock().setType(Material.SOUL_LANTERN, false);
            }
        }
        for (int roomZ : new int[]{-48, -34, -21}) buildChamber(at, roomZ, b.wall);
        at.clone().add(0, 0, -60).getBlock().setType(Material.IRON_BLOCK, false);
        plugin.getConfig().set("dungeons." + b.name(), at);
        plugin.getConfig().set("unlocked." + b.name(), false);
        plugin.saveConfig();
        spawnCaptives(b, at);
        buildLootChest(b, at.clone().add(-3, 0, -34));
        buildLootChest(b, at.clone().add(3, 0, -48));
    }

    private void buildChamber(Location at, int z, Material wall) {
        for (int x = -9; x <= 9; x++) for (int dz = -5; dz <= 5; dz++) {
            at.clone().add(x, -1, z + dz).getBlock().setType(wall, false);
            at.clone().add(x, 6, z + dz).getBlock().setType(wall, false);
            if (Math.abs(x) == 9 || Math.abs(dz) == 5) for (int y = 0; y < 6; y++)
                at.clone().add(x, y, z + dz).getBlock().setType(wall, false);
        }
        at.clone().add(-7, 2, z).getBlock().setType(Material.SOUL_LANTERN, false);
        at.clone().add(7, 2, z).getBlock().setType(Material.SOUL_LANTERN, false);
    }

    private void buildLootChest(Boss b, Location l) {
        l.getBlock().setType(Material.CHEST, false);
        if (!(l.getBlock().getState() instanceof org.bukkit.block.Chest chest)) return;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        if (r.nextInt(5) == 0) return; // intentional empty chest troll
        Material[] loot = {Material.DIAMOND, Material.DIAMOND_CHESTPLATE, Material.DIAMOND_LEGGINGS,
                Material.NETHERITE_INGOT, Material.ANCIENT_DEBRIS, Material.GOLDEN_APPLE, Material.TOTEM_OF_UNDYING};
        for (int n = 0; n < 2 + r.nextInt(3); n++) {
            Material m = loot[r.nextInt(loot.length)];
            chest.getBlockInventory().addItem(new ItemStack(m, m == Material.ANCIENT_DEBRIS ? 1 : 1 + r.nextInt(3)));
        }
    }

    private void spawnCaptives(Boss b, Location at) {
        String[][] roster = {
            {"Goblin Brute — Gruk the Shackled", "Goblin Scout — Vex the Captive", "Goblin Shaman — Morga the Bound", "Goblin Guard — Kraz", "Goblin Archer — Zik"},
            {"Frost Goblin — Hruk Ice-Bitten", "Frost Goblin — Nokk the Frozen", "Ice Shaman — Ygra", "Frost Guard — Thrum"},
            {"Ember Goblin — Ashfang", "Fire Goblin — Cinder-Eye", "Ember Brute — Rok", "Furnace Guard — Vul"},
            {"Frost Goblin — Siv", "Ice Witch — Mira the Imprisoned", "Crystal Adept — Kell", "Ice Warden — Ruun"},
            {"Rift Goblin — Vex", "Shadow Goblin — Nhar", "Phantom Goblin — Gloomfang", "Rift Guard — Zul"},
            {"God-Touched Goblin — Gruk", "Heartless Goblin — Nogg", "Rift Prisoner — Vex", "Bound Oracle — Morra", "Abyss Warden — Thruk", "Soul-Caged Archer — Zik"}
        };
        EntityType[] types = {EntityType.VINDICATOR, EntityType.PILLAGER, EntityType.WITCH, EntityType.EVOKER, EntityType.STRAY};
        String[] names = roster[b.ordinal()];
        int count = b == Boss.GOD ? 18 : 10;
        for (int n = 0; n < count; n++) {
            int z = -12 - (n % 5) * 9;
            int x = (n % 2 == 0 ? -2 : 2) + (n % 3 - 1);
            EntityType type = types[(n + b.ordinal()) % types.length];
            LivingEntity mob = (LivingEntity) at.getWorld().spawnEntity(at.clone().add(x, 1, z), type);
            mob.setPersistent(true);
            mob.setRemoveWhenFarAway(false);
            mob.getPersistentDataContainer().set(captiveKey, PersistentDataType.BYTE, (byte) 1);
            mob.customName(Component.text(names[n % names.length], NamedTextColor.DARK_GREEN));
            mob.setCustomNameVisible(true);
            if (mob instanceof Mob m) {
                m.setCanPickupItems(false);
                if (m.getAttribute(Attribute.ATTACK_DAMAGE) != null) m.getAttribute(Attribute.ATTACK_DAMAGE).setBaseValue(b == Boss.GOD ? 12 : 8);
                if (m.getAttribute(Attribute.MOVEMENT_SPEED) != null) m.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(.34);
            }
            if (type == EntityType.EVOKER || type == EntityType.WITCH || type == EntityType.PILLAGER) {
                set(mob, Attribute.MAX_HEALTH, b == Boss.GOD ? 65 : 42);
                mob.setHealth(b == Boss.GOD ? 65 : 42);
            }
        }
    }

    @EventHandler
    public void onExplore(PlayerMoveEvent e) {
        if (e.getTo() == null || e.getFrom().getBlockX() == e.getTo().getBlockX() && e.getFrom().getBlockZ() == e.getTo().getBlockZ()) return;
        for (Boss b : Boss.values()) {
            Location c = center(b);
            if (c == null || c.getWorld() == null || !c.getWorld().equals(e.getTo().getWorld())) continue;
            if (!plugin.getConfig().getBoolean("unlocked." + b.name(), false)) continue;
            boolean inside = Math.abs(e.getTo().getX() - c.getX()) <= 20 && e.getTo().getZ() <= c.getZ() + 20 && e.getTo().getZ() >= c.getZ() - 62;
            if (inside && lastDungeon.get(e.getPlayer().getUniqueId()) != b) {
                lastDungeon.put(e.getPlayer().getUniqueId(), b);
                plugin.getServer().broadcast(Component.text("DUNGEON ENTRY: " + e.getPlayer().getName() + " has entered " + b.title + "!", NamedTextColor.LIGHT_PURPLE));
            } else if (!inside && lastDungeon.get(e.getPlayer().getUniqueId()) == b) lastDungeon.remove(e.getPlayer().getUniqueId());
        }
    }

    private boolean isDoorBlock(Location l) {
        for (Boss b : Boss.values()) {
            Location c = center(b);
            if (c != null && c.getWorld() != null && c.getWorld().equals(l.getWorld()) && c.clone().add(0, 0, -60).distanceSquared(l) <= 4) return true;
        }
        return false;
    }

    @EventHandler
    public void onBreak(BlockBreakEvent e) {
        if (isDoorBlock(e.getBlock().getLocation()) || isGodAltar(e.getBlock().getLocation())) e.setCancelled(true);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("key")) {
            if (!(sender instanceof Player p) || !p.isOp()) { sender.sendMessage("Only operators can create Dungeon Master Keys."); return true; }
            p.getInventory().addItem(masterKey());
            p.sendMessage(Component.text("Dungeon Master Key created. Use it at a dungeon entrance.", NamedTextColor.GOLD));
            return true;
        }
        if (args.length != 2) return false;
        Boss b;
        try { b = Boss.valueOf(args[1].toUpperCase()); }
        catch (IllegalArgumentException ex) { return false; }
        if (args[0].equalsIgnoreCase("build") && sender instanceof Player p) {
            if (!p.isOp()) { p.sendMessage("Operator only."); return true; }
            if (center(b) != null) { p.sendMessage(Component.text("This unique dungeon already exists. It cannot be generated twice.", NamedTextColor.RED)); return true; }
            Location at = p.getLocation().getBlock().getLocation().add(0.5, 0, 0.5);
            build(b, at);
            if (b == Boss.GOD) p.teleport(at.clone().add(0, 0, -3));
            sender.sendMessage(Component.text(b.title + " dungeon built and sealed. Use /dungeon key at its entrance.", NamedTextColor.GOLD));
        } else if (args[0].equalsIgnoreCase("locate")) {
            Location c = center(b);
            sender.sendMessage(c == null || c.getWorld() == null ? "Not built yet."
                    : b.title + ": " + c.getBlockX() + " " + c.getBlockY() + " " + c.getBlockZ() + " in " + c.getWorld().getName());
        } else return false;
        return true;
    }
}
