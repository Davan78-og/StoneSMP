package me.kinetix.stones;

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
import org.bukkit.util.Vector;

final class Items implements Listener, CommandExecutor {

    enum Relic {
        CLEAVER("Butcher's Cleaver", Material.NETHERITE_AXE, "Kills give you 5s of Strength"),
        FIST("Giant's Fist", Material.MACE, "Hits launch nearby players"),
        EMBER("Ember Blade", Material.NETHERITE_SWORD, "Right-click to shoot a fireball"),
        FROSTBOW("Frostbite Bow", Material.BOW, "Arrows freeze and hold their target for 5s"),
        CLOAK("Phantom Cloak", Material.NETHERITE_CHESTPLATE, "Speed burst at low health"),
        GAUNTLET("God's Gauntlet", Material.BREEZE_ROD, "Sneak + right-click picks, right-click casts"),
        VOID_REAPER("Void Reaper", Material.NETHERITE_SWORD, "Right-click to unleash a short-range void burst"),
        WORLDBREAKER("Worldbreaker Axe", Material.NETHERITE_AXE, "Right-click to release a heavy shockwave"),
        DIVINE_SPEAR("Divine Spear", Material.TRIDENT, "A returning spear charged with lightning"),
        GLACIER_BOW("Glacier Bow", Material.BOW, "Fires piercing frost shots"),
        SHADOWBORN("Shadowborn Armour", Material.NETHERITE_CHESTPLATE, "A defensive shadow burst at low health"),
        DOMINION("Crown of Dominion", Material.GOLDEN_HELMET, "Strengthens nearby allies"),
        CHAOS_HEART("Heart of Chaos", Material.HEART_OF_THE_SEA, "Temporarily empowers its bearer"),
        REALITY_CORE("Reality Core", Material.AMETHYST_SHARD, "Creates a brief protective field");

        final String title, info; final Material material;
        Relic(String t, Material m, String i) { this.title = t; this.material = m; this.info = i; }
    }

    // same order as the first five relics, so each ruin holds its own item
    enum Ruin { SHRINE, TOWER, ALTAR, FORGE, CRYPT, PRISON, ARCANE_TOWER, FORSAKEN_MINE, CURSED_CASTLE, LOST_TEMPLE, CRYSTAL_CAVERN }

    private final KinetixStones plugin;
    private final NamespacedKey relicKey, pickKey, frostKey;
    private final Map<String, Long> cooldowns = new HashMap<>();
    private final Map<UUID, Long> rooted = new HashMap<>();

    Items(KinetixStones plugin) {
        this.plugin = plugin;
        relicKey = new NamespacedKey(plugin, "relic");
        pickKey = new NamespacedKey(plugin, "pick");
        frostKey = new NamespacedKey(plugin, "frost");
    }

    ItemStack create(Relic r) {
        ItemStack i = new ItemStack(r.material);
        ItemMeta m = i.getItemMeta();
        m.displayName(Component.text(r.title, NamedTextColor.LIGHT_PURPLE));
        m.setCustomModelData(201 + r.ordinal());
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
            case VOID_REAPER -> m.addEnchant(Enchantment.SHARPNESS, 8, true);
            case WORLDBREAKER -> { m.addEnchant(Enchantment.DENSITY, 8, true); m.addEnchant(Enchantment.BREACH, 4, true); }
            case DIVINE_SPEAR -> { m.addEnchant(Enchantment.IMPALING, 7, true); m.addEnchant(Enchantment.LOYALTY, 3, true); }
            case GLACIER_BOW -> { m.addEnchant(Enchantment.POWER, 8, true); m.addEnchant(Enchantment.PUNCH, 3, true); }
            case SHADOWBORN -> m.addEnchant(Enchantment.PROTECTION, 8, true);
            case DOMINION -> m.addEnchant(Enchantment.PROTECTION, 6, true);
            case CHAOS_HEART, REALITY_CORE -> { }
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
                && (relic(p.getInventory().getChestplate()) == Relic.CLOAK || relic(p.getInventory().getChestplate()) == Relic.SHADOWBORN)
                && ready(p, Relic.SHADOWBORN, 45)) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 120, 1));
            p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 80, 0));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onShoot(EntityShootBowEvent e) {
        if (e.getEntity() instanceof Player && (relic(e.getBow()) == Relic.FROSTBOW || relic(e.getBow()) == Relic.GLACIER_BOW))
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
        } else if (r == Relic.VOID_REAPER && ready(p, r, 12)) {
            p.getWorld().spawnParticle(Particle.PORTAL, p.getLocation().add(0, 1, 0), 90, 2, 1, 2, .2);
            for (Entity target : p.getNearbyEntities(5, 3, 5)) if (target instanceof LivingEntity living && target != p) {
                living.damage(9, p); living.setVelocity(p.getLocation().getDirection().multiply(-1.2).setY(.55));
            }
        } else if (r == Relic.WORLDBREAKER && ready(p, r, 16)) {
            p.getWorld().spawnParticle(Particle.EXPLOSION, p.getLocation(), 3, 1, .2, 1, .1);
            for (Entity target : p.getNearbyEntities(7, 3, 7)) if (target instanceof LivingEntity living && target != p) {
                living.damage(12, p); Vector push = living.getLocation().toVector().subtract(p.getLocation().toVector()).normalize();
                living.setVelocity(push.multiply(1.8).setY(.8));
            }
        } else if (r == Relic.DOMINION && ready(p, r, 35)) {
            for (Player ally : p.getLocation().getNearbyPlayers(8)) ally.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 160, 0));
            p.getWorld().spawnParticle(Particle.END_ROD, p.getLocation().add(0, 1, 0), 70, 4, 2, 4, .05);
        } else if (r == Relic.CHAOS_HEART && ready(p, r, 50)) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.STRENGTH, 200, 1));
            p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 200, 0));
            p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, 200, 1));
        } else if (r == Relic.REALITY_CORE && ready(p, r, 45)) {
            p.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, 240, 2));
            p.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 120, 1));
            p.getWorld().spawnParticle(Particle.END_ROD, p.getLocation().add(0, 1, 0), 100, 2, 1, 2, .1);
        } else if (r == Relic.GAUNTLET) {
            e.setCancelled(true);
            KinetixStones.Stone[] all = KinetixStones.Stone.values();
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
            case PRISON -> Material.IRON_BLOCK;
            case ARCANE_TOWER -> Material.PURPUR_BLOCK;
            case FORSAKEN_MINE -> Material.DEEPSLATE_TILES;
            case CURSED_CASTLE -> Material.CRACKED_STONE_BRICKS;
            case LOST_TEMPLE -> Material.MOSSY_COBBLESTONE;
            case CRYSTAL_CAVERN -> Material.AMETHYST_BLOCK;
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
                    default -> {
                        if (corner) for (int y = 0; y < 5; y++) put(at, x, y, z, floor);
                        if (edge && (x + z) % 2 == 0) put(at, x, 0, z, floor);
                    }
                }
            }
        put(at, 0, 0, 1, Material.CHEST);
        Block b = at.clone().add(0, 0, 1).getBlock();
        if (b.getState() instanceof Chest chest) {
            if (ruin.ordinal() < 5) chest.getBlockInventory().addItem(create(Relic.values()[ruin.ordinal()]));
            else if (ThreadLocalRandom.current().nextBoolean()) chest.getBlockInventory().addItem(create(Relic.values()[6 + ThreadLocalRandom.current().nextInt(8)]));
            Material[] loot = {Material.DIAMOND_BLOCK, Material.GOLD_BLOCK, Material.IRON_BLOCK,
                    Material.ENDER_PEARL, Material.BLAZE_ROD, Material.GHAST_TEAR, Material.GOLDEN_APPLE};
            ThreadLocalRandom rng = ThreadLocalRandom.current();
            for (int i = 0; i < 4; i++)
                chest.getBlockInventory().addItem(new ItemStack(loot[rng.nextInt(loot.length)], 1 + rng.nextInt(2)));
            if (rng.nextInt(5) == 0) chest.getBlockInventory().addItem(new ItemStack(Material.TOTEM_OF_UNDYING));
        }
        Location trollLoc = at.clone().add(2, 0, 2);
        trollLoc.getBlock().setType(Material.CHEST, false);
        if (trollLoc.getBlock().getState() instanceof Chest trollChest) {
            ThreadLocalRandom trollRng = ThreadLocalRandom.current();
            if (trollRng.nextInt(3) != 0) {
                trollChest.getBlockInventory().addItem(new ItemStack(Material.DIAMOND, 1 + trollRng.nextInt(3)));
                if (trollRng.nextBoolean()) trollChest.getBlockInventory().addItem(new ItemStack(Material.GOLDEN_APPLE));
            }
        }
        String key = "ruins." + at.getWorld().getName() + "." + at.getBlockX() + "." + at.getBlockZ();
        plugin.getConfig().set(key, ruin.name());
        plugin.saveConfig();
        spawnRuinGuards(ruin, at);
    }

    private void spawnRuinGuards(Ruin ruin, Location at) {
        EntityType[] types = {EntityType.PILLAGER, EntityType.VINDICATOR, EntityType.WITCH};
        String[] names = {"Captured Scout", "Prison Guard", "Bound Shaman", "Forsaken Archer"};
        int count = 2 + ThreadLocalRandom.current().nextInt(3);
        for (int n = 0; n < count; n++) {
            EntityType type = types[ThreadLocalRandom.current().nextInt(types.length)];
            LivingEntity mob = (LivingEntity) at.getWorld().spawnEntity(at.clone().add(n % 3 - 1, 1, n / 3 + 2), type);
            mob.setPersistent(true);
            mob.setRemoveWhenFarAway(false);
            mob.customName(Component.text(names[ThreadLocalRandom.current().nextInt(names.length)], NamedTextColor.DARK_GREEN));
            mob.setCustomNameVisible(true);
            mob.getPersistentDataContainer().set(new NamespacedKey(plugin, "ruin_guard"), PersistentDataType.BYTE, (byte) 1);
        }
    }

    private void put(Location at, int x, int y, int z, Material m) { at.clone().add(x, y, z).getBlock().setType(m, false); }


    @EventHandler(ignoreCancelled = true)
    public void onExplore(PlayerMoveEvent e) {
        if (e.getTo() == null || e.getFrom().getBlockX() == e.getTo().getBlockX() && e.getFrom().getBlockZ() == e.getTo().getBlockZ()) return;
        String world = e.getTo().getWorld().getName();
        String prefix = "ruins." + world + ".";
        // Announce the first discovery of each registered structure for this player.
        org.bukkit.configuration.ConfigurationSection ws = plugin.getConfig().getConfigurationSection(prefix.substring(0, prefix.length()-1));
        if (ws == null) return;
        for (String xKey : ws.getKeys(false)) {
            org.bukkit.configuration.ConfigurationSection xs = ws.getConfigurationSection(xKey);
            if (xs == null) continue;
            for (String zKey : xs.getKeys(false)) {
                int x, z;
                try { x = Integer.parseInt(xKey); z = Integer.parseInt(zKey); } catch (NumberFormatException ex) { continue; }
                if (e.getTo().distanceSquared(new Location(e.getTo().getWorld(), x + .5, e.getTo().getY(), z + .5)) <= 12 * 12) {
                    String id = "discover.ruin." + world + "." + x + "." + z;
                    if (!e.getPlayer().getPersistentDataContainer().has(new NamespacedKey(plugin, id.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9/._-]", "_")))) {
                        e.getPlayer().getPersistentDataContainer().set(new NamespacedKey(plugin, id.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9/._-]", "_")), PersistentDataType.BYTE, (byte) 1);
                        plugin.getServer().broadcast(Component.text("STRUCTURE DISCOVERED! " + e.getPlayer().getName() + " found " + xs.getString(zKey) + "!", NamedTextColor.GOLD));
                    }
                }
            }
        }
    }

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
