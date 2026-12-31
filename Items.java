package me.stonesmp;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.command.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.*;
import org.bukkit.event.enchantment.PrepareItemEnchantEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.inventory.PrepareGrindstoneEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkPopulateEvent;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

final class Items implements Listener, CommandExecutor {

    enum Relic {
        CLEAVER("Butcher's Cleaver", Material.NETHERITE_AXE, "Kills give you 5s of Strength"),
        FIST("Giant's Fist", Material.MACE, "Hits launch nearby players"),
        EMBER("Ember Blade", Material.NETHERITE_SWORD, "Right-click to shoot a fireball"),
        FROSTBOW("Frostbite Bow", Material.BOW, "Arrows freeze and hold their target for 5s"),
        CLOAK("Phantom Cloak", Material.NETHERITE_CHESTPLATE, "Speed burst at low health"),
        GAUNTLET("God's Gauntlet", Material.BREEZE_ROD, "Sneak + right-click picks, right-click casts");

        final String title, info; final Material material;
        Relic(String t, Material m, String i) { this.title = t; this.material = m; this.info = i; }
    }

    // same order as the first five relics, so each ruin holds its own item
    enum Ruin { SHRINE, TOWER, ALTAR, FORGE, CRYPT }

    private final StoneSMP plugin;
    private final NamespacedKey relicKey, pickKey, frostKey;
    private final Map<String, Long> cooldowns = new HashMap<>();
    private final Map<UUID, Long> rooted = new HashMap<>();

    Items(StoneSMP plugin) {
        this.plugin = plugin;
        relicKey = new NamespacedKey(plugin, "relic");
        pickKey = new NamespacedKey(plugin, "pick");
        frostKey = new NamespacedKey(plugin, "frost");
    }

    ItemStack create(Relic r) {
        ItemStack i = new ItemStack(r.material);
        ItemMeta m = i.getItemMeta();
        m.displayName(Component.text(r.title, NamedTextColor.LIGHT_PURPLE));
        m.lore(List.of(Component.text(r.info)));
        m.setEnchantmentGlintOverride(false);
        m.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        m.setUnbreakable(true);
        switch (r) {
            case CLEAVER -> m.addEnchant(Enchantment.SHARPNESS, 7, true);
            case FIST -> {
                m.addEnchant(Enchantment.DENSITY, 6, true);
                m.addEnchant(Enchantment.BREACH, 3, true);
            }
            case EMBER -> {
                m.addEnchant(Enchantment.SHARPNESS, 7, true);
                m.addEnchant(Enchantment.FIRE_ASPECT, 2, true);
            }
            case FROSTBOW -> {
                m.addEnchant(Enchantment.POWER, 7, true);
                m.addEnchant(Enchantment.PUNCH, 3, true);
            }
            case CLOAK -> m.addEnchant(Enchantment.PROTECTION, 7, true);
            case GAUNTLET -> { }
        }
        m.getPersistentDataContainer().set(relicKey, PersistentDataType.STRING, r.name());
        i.setItemMeta(m);
        return i;
    }

    private Relic relic(ItemStack i) {
        if (i == null || !i.hasItemMeta()) return null;
        String v = i.getItemMeta().getPersistentDataContainer().get(relicKey, PersistentDataType.STRING);
        return v == null ? null : Relic.valueOf(v);
    }

    private boolean ready(Player p, Relic r, int seconds) {
        long now = System.currentTimeMillis(), at = cooldowns.getOrDefault(p.getUniqueId() + r.name(), 0L);
        if (now < at) return false;
        cooldowns.put(p.getUniqueId() + r.name(), now + seconds * 1000L);
        return true;
    }

    @EventHandler
    public void onKill(EntityDeathEvent e) {
        Player p = e.getEntity().getKiller();
        if (p != null && relic(p.getInventory().getItemInMainHand()) == Relic.CLEAVER)
            p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 100, 0));
    }

    @EventHandler(ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Player p && e.getCause() == EntityDamageEvent.DamageCause.ENTITY_ATTACK
                && relic(p.getInventory().getItemInMainHand()) == Relic.FIST && ready(p, Relic.FIST, 10))
            for (Player o : e.getEntity().getLocation().getNearbyPlayers(4))
                if (o != p) o.setVelocity(new org.bukkit.util.Vector(0, 1.1, 0));
    }

    @EventHandler(ignoreCancelled = true)
    public void onHurt(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && p.getHealth() - e.getFinalDamage() <= 8
                && relic(p.getInventory().getChestplate()) == Relic.CLOAK && ready(p, Relic.CLOAK, 45))
            p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 120, 1));
    }

    @EventHandler(ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent e) {
        if (e.getEntity() instanceof Player && relic(e.getBow()) == Relic.FROSTBOW)
            e.getProjectile().getPersistentDataContainer().set(frostKey, PersistentDataType.BYTE, (byte) 1);
    }

    @EventHandler
    public void onArrow(ProjectileHitEvent e) {
        if (!(e.getHitEntity() instanceof LivingEntity t) || !e.getEntity().getPersistentDataContainer().has(frostKey)
                || t == e.getEntity().getShooter() || (t instanceof Player p && p.isBlocking())) return;
        t.setFreezeTicks(t.getMaxFreezeTicks() + 200); // frostbite for about 5 seconds
        long now = System.currentTimeMillis();
        // 5s hold, then 5s of immunity so nobody can be locked forever
        if (now < rooted.getOrDefault(t.getUniqueId(), 0L) + 5000) return;
        rooted.put(t.getUniqueId(), now + 5000);
        if (!(t instanceof Player)) t.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 100, 255));
    }

    boolean isRooted(Player p) { return System.currentTimeMillis() < rooted.getOrDefault(p.getUniqueId(), 0L); }

    @EventHandler(ignoreCancelled = true) // can look around and fall, but not walk or jump
    public void onMove(PlayerMoveEvent e) {
        if (!isRooted(e.getPlayer())) return;
        Location from = e.getFrom(), to = e.getTo();
        if (from.getX() == to.getX() && from.getZ() == to.getZ() && to.getY() <= from.getY()) return;
        Location held = from.clone();
        held.setY(Math.min(from.getY(), to.getY()));
        held.setYaw(to.getYaw());
        held.setPitch(to.getPitch());
        e.setTo(held);
    }

    @EventHandler
    public void onPearl(PlayerTeleportEvent e) {
        if (e.getCause() == PlayerTeleportEvent.TeleportCause.ENDER_PEARL && isRooted(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler
    public void onEnchant(PrepareItemEnchantEvent e) {
        if (relic(e.getItem()) != null) e.setCancelled(true);
    }

    @EventHandler
    public void onAnvil(PrepareAnvilEvent e) {
        if (relic(e.getInventory().getItem(0)) != null || relic(e.getInventory().getItem(1)) != null) e.setResult(null);
    }

    @EventHandler
    public void onGrindstone(PrepareGrindstoneEvent e) {
        if (relic(e.getInventory().getItem(0)) != null || relic(e.getInventory().getItem(1)) != null) e.setResult(null);
    }

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        Relic r = relic(e.getItem());
        if (r == Relic.EMBER && ready(p, r, 5)) {
            p.launchProjectile(SmallFireball.class, p.getEyeLocation().getDirection()).setIsIncendiary(false);
        } else if (r == Relic.GAUNTLET) {
            e.setCancelled(true);
            StoneSMP.Stone[] all = StoneSMP.Stone.values();
            int pick = p.getPersistentDataContainer().getOrDefault(pickKey, PersistentDataType.INTEGER, 0);
            if (p.isSneaking()) {
                pick = (pick + 1) % all.length;
                p.getPersistentDataContainer().set(pickKey, PersistentDataType.INTEGER, pick);
                p.sendActionBar(all[pick].label());
            } else if (System.currentTimeMillis() < cooldowns.getOrDefault(p.getUniqueId() + r.name(), 0L)) {
                p.sendActionBar(Component.text("The Gauntlet is recharging"));
            } else if (plugin.cast(p, all[pick])) {
                ready(p, r, 180);
            }
        }
    }

    @EventHandler
    public void onCraft(PrepareItemCraftEvent e) {
        for (ItemStack i : e.getInventory().getMatrix())
            if (relic(i) == Relic.GAUNTLET) e.getInventory().setResult(null);
    }

    @EventHandler // rare ruins in newly generated overworld chunks
    public void onPopulate(ChunkPopulateEvent e) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        if (e.getWorld().getEnvironment() != World.Environment.NORMAL || rng.nextInt(1500) != 0) return;
        int x = e.getChunk().getX() * 16 + 8, z = e.getChunk().getZ() * 16 + 8;
        Block ground = e.getWorld().getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        if (ground.isLiquid()) return;
        build(Ruin.values()[rng.nextInt(Ruin.values().length)], ground.getLocation().add(0, 1, 0));
    }

    private void build(Ruin ruin, Location at) {
        Material floor = switch (ruin) {
            case SHRINE -> Material.MOSSY_STONE_BRICKS;
            case TOWER -> Material.DEEPSLATE_BRICKS;
            case ALTAR -> Material.CALCITE;
            case FORGE -> Material.POLISHED_BLACKSTONE_BRICKS;
            case CRYPT -> Material.TUFF_BRICKS;
        };
        for (int x = -3; x <= 3; x++)
            for (int z = -3; z <= 3; z++) {
                put(at, x, -1, z, floor);
                boolean corner = Math.abs(x) == 3 && Math.abs(z) == 3;
                boolean edge = Math.abs(x) == 3 || Math.abs(z) == 3;
                switch (ruin) {
                    case SHRINE -> { if (corner) { for (int y = 0; y < 4; y++) put(at, x, y, z, floor); put(at, x, 4, z, Material.LANTERN); } }
                    case TOWER -> { if (edge && !(z == -3 && x == 0)) for (int y = 0; y < 8; y++) put(at, x, y, z, floor); }
                    case ALTAR -> { if (corner) { put(at, x, 0, z, Material.AMETHYST_BLOCK); put(at, x, 1, z, Material.AMETHYST_BLOCK); put(at, x, 2, z, Material.END_ROD); } }
                    case FORGE -> {
                        if (edge && z != -3) put(at, x, 0, z, floor);
                        if (corner) { for (int y = 0; y < 4; y++) put(at, x, y, z, floor); put(at, x, 4, z, Material.SHROOMLIGHT); }
                    }
                    case CRYPT -> {
                        if (edge && !(z == -3 && x == 0)) for (int y = 0; y < 3; y++) put(at, x, y, z, floor);
                        put(at, x, 3, z, floor);
                    }
                }
            }
        put(at, 0, 0, 1, Material.CHEST);
        Block b = at.clone().add(0, 0, 1).getBlock();
        if (b.getState() instanceof Chest chest) {
            chest.getBlockInventory().addItem(create(Relic.values()[ruin.ordinal()]));
            Material[] loot = {Material.DIAMOND_BLOCK, Material.GOLD_BLOCK, Material.IRON_BLOCK,
                    Material.ENDER_PEARL, Material.BLAZE_ROD, Material.GHAST_TEAR, Material.GOLDEN_APPLE};
            ThreadLocalRandom rng = ThreadLocalRandom.current();
            for (int i = 0; i < 4; i++)
                chest.getBlockInventory().addItem(new ItemStack(loot[rng.nextInt(loot.length)], 1 + rng.nextInt(2)));
            if (rng.nextInt(5) == 0) chest.getBlockInventory().addItem(new ItemStack(Material.TOTEM_OF_UNDYING));
        }
    }

    private void put(Location at, int x, int y, int z, Material m) { at.clone().add(x, y, z).getBlock().setType(m, false); }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        try {
            if (cmd.getName().equals("ruin") && args.length == 1 && sender instanceof Player p) {
                build(Ruin.valueOf(args[0].toUpperCase()), p.getLocation().getBlock().getLocation());
                return true;
            }
            if (cmd.getName().equals("relic") && args.length == 2) {
                Player p = plugin.getServer().getPlayerExact(args[0]);
                if (p == null) sender.sendMessage("Player not online.");
                else p.getInventory().addItem(create(Relic.valueOf(args[1].toUpperCase())));
                return true;
            }
        } catch (IllegalArgumentException ex) { return false; }
        return false;
    }
}
