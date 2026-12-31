package me.kinetix.stones;

import java.time.Duration;
import me.kinetix.dungeons.Dungeons;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

public final class KinetixStones extends JavaPlugin implements Listener {

    enum Stone {
        SPACE(NamedTextColor.BLUE, 20, Material.BLUE_DYE, Material.SHULKER_SHELL, Material.ENDER_PEARL, Material.DIAMOND_BLOCK),
        TIME(NamedTextColor.GREEN, 45, Material.LIME_DYE, Material.ECHO_SHARD, Material.CLOCK, Material.GOLD_BLOCK),
        POWER(NamedTextColor.DARK_PURPLE, 40, Material.PURPLE_DYE, Material.HEAVY_CORE, Material.OBSIDIAN, Material.IRON_BLOCK),
        MIND(NamedTextColor.YELLOW, 45, Material.YELLOW_DYE, Material.WITHER_SKELETON_SKULL, Material.EMERALD_BLOCK, Material.AMETHYST_BLOCK),
        REALITY(NamedTextColor.RED, 60, Material.RED_DYE, Material.GOLDEN_APPLE, Material.BLAZE_ROD, Material.LAPIS_BLOCK),
        SOUL(NamedTextColor.GOLD, 90, Material.ORANGE_DYE, Material.NETHERITE_INGOT, Material.GHAST_TEAR, Material.SOUL_SAND);

        final NamedTextColor color; final int cooldown; final Material icon, middle, side, corner;
        Stone(NamedTextColor c, int cd, Material icon, Material middle, Material side, Material corner) {
            this.color = c; this.cooldown = cd; this.icon = icon; this.middle = middle; this.side = side; this.corner = corner;
        }
        Component label() { return Component.text(name() + " STONE", color); }
    }

    private NamespacedKey stoneKey, spunKey, itemKey, soulKey, heldKey, selectedKey;
    
    Items items;
    private Dungeons dungeons;
    private final Map<String, Long> cooldowns = new HashMap<>();
    private final Map<UUID, Deque<Snapshot>> history = new HashMap<>();
    private final Set<UUID> spinning = new HashSet<>();
    private final Map<UUID, BossBar> wheelBars = new HashMap<>();
    private final Map<UUID, Runnable> hidden = new HashMap<>();

    record Snapshot(Location loc, double health) {}

    @Override
    public void onEnable() {
        getConfig().addDefault("resource-pack.url", "");
        getConfig().addDefault("resource-pack.sha1", "");
        getConfig().addDefault("heart_pieces", List.of());
        getConfig().options().copyDefaults(true);
        saveConfig();
        stoneKey = new NamespacedKey(this, "stone");
        spunKey = new NamespacedKey(this, "spun");
        itemKey = new NamespacedKey(this, "item");
        soulKey = new NamespacedKey(this, "soul");
        heldKey = new NamespacedKey(this, "held");
        selectedKey = new NamespacedKey(this, "selected");
        items = new Items(this);
        getServer().getPluginManager().registerEvents(items, this);
        getCommand("relic").setExecutor(items);
        getCommand("ruin").setExecutor(items);
        dungeons = new Dungeons(this);
        getServer().getPluginManager().registerEvents(dungeons, this);
        getCommand("dungeon").setExecutor(dungeons);
        getServer().getPluginManager().registerEvents(this, this);
        for (Stone s : Stone.values()) addRecipe(s);
        // 5 seconds of history for the Time stone (20 samples, 5 ticks apart)
        getServer().getScheduler().runTaskTimer(this, () -> {
            for (Player p : getServer().getOnlinePlayers()) {
                if (p.isDead()) continue;
                Deque<Snapshot> d = history.computeIfAbsent(p.getUniqueId(), k -> new ArrayDeque<>());
                d.addLast(new Snapshot(p.getLocation(), p.getHealth()));
                if (d.size() > 20) d.removeFirst();
            }
        }, 0, 5);
        // Lightweight held-stone aura: two rotating particle rings, visible to nearby players.
        getServer().getScheduler().runTaskTimer(this, this::tickHeldAuras, 0, 2);
    }

    @Override
    public void onDisable() {
        new ArrayList<>(hidden.values()).forEach(Runnable::run);
        getServer().getOnlinePlayers().forEach(this::clearSoul);
        if (dungeons != null) dungeons.clear();
    }

    private void tickHeldAuras() {
        for (Player p : getServer().getOnlinePlayers()) {
            if (p.isDead()) continue;
            ItemStack hand = p.getInventory().getItemInMainHand();
            if (!isHeld(hand)) hand = p.getInventory().getItemInOffHand();
            if (!isHeld(hand)) continue;
            Stone stone = stoneOf(p);
            if (stone == null) continue;
            Color color = switch (stone) {
                case SPACE -> Color.fromRGB(45, 125, 255);
                case TIME -> Color.fromRGB(65, 255, 120);
                case POWER -> Color.fromRGB(175, 55, 255);
                case MIND -> Color.fromRGB(255, 225, 55);
                case REALITY -> Color.fromRGB(255, 55, 75);
                case SOUL -> Color.fromRGB(255, 155, 45);
            };
            Location base = p.getEyeLocation().add(p.getLocation().getDirection().multiply(0.42)).add(0, -0.32, 0);
            long tick = p.getWorld().getGameTime();
            for (int i = 0; i < 8; i++) {
                double angle = (tick * 0.13) + (Math.PI * 2 * i / 8.0);
                double x = Math.cos(angle) * 0.38;
                double z = Math.sin(angle) * 0.38;
                double y = Math.sin(angle * 1.7) * 0.12;
                Location point = base.clone().add(x, y, z);
                p.getWorld().spawnParticle(Particle.DUST, point, 1, 0, 0, 0, 0,
                        new Particle.DustOptions(color, 1.15f));
            }
            if (tick % 8 == 0) p.getWorld().spawnParticle(Particle.END_ROD, base, 1, .12, .12, .12, .005);
        }
    }

    private void abilityBurst(Player p, Stone stone) {
        Location at = p.getLocation().add(0, 1, 0);
        Particle main = switch (stone) {
            case SPACE -> Particle.PORTAL;
            case TIME -> Particle.WAX_ON;
            case POWER -> Particle.ELECTRIC_SPARK;
            case MIND -> Particle.ENCHANT;
            case REALITY -> Particle.REVERSE_PORTAL;
            case SOUL -> Particle.SOUL_FIRE_FLAME;
        };
        p.getWorld().spawnParticle(main, at, 65, .8, .9, .8, .16);
        p.getWorld().spawnParticle(Particle.END_ROD, at, 18, .55, .7, .55, .04);
        p.getWorld().playSound(p.getLocation(), Sound.BLOCK_BEACON_POWER_SELECT, .8f, 1.15f + stone.ordinal() * .08f);
    }

    private void addRecipe(Stone s) {
        ItemStack item = new ItemStack(s.icon);
        ItemMeta m = item.getItemMeta();
        m.displayName(s.label());
        m.setCustomModelData(101 + s.ordinal());
        m.lore(List.of(Component.text("Right-click to absorb")));
        m.setEnchantmentGlintOverride(true);
        m.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, s.name());
        item.setItemMeta(m);
        ShapedRecipe r = new ShapedRecipe(new NamespacedKey(this, s.name().toLowerCase()), item);
        r.shape("CTC", "SMS", "CSC");
        r.setIngredient('C', s.corner);
        r.setIngredient('T', Material.TOTEM_OF_UNDYING);
        r.setIngredient('S', s.side);
        r.setIngredient('M', s.middle);
        getServer().addRecipe(r);
    }

    private Stone stoneOf(Player p) {
        String v = p.getPersistentDataContainer().get(stoneKey, PersistentDataType.STRING);
        if (v == null) return null;
        if (v.equals("GOD")) v = p.getPersistentDataContainer().getOrDefault(selectedKey, PersistentDataType.STRING, "SPACE");
        return Stone.valueOf(v);
    }

    private void give(Player p, Stone s) {
        p.getPersistentDataContainer().set(stoneKey, PersistentDataType.STRING, s.name());
        p.getPersistentDataContainer().set(spunKey, PersistentDataType.BYTE, (byte) 1);
        p.showTitle(Title.title(
                Component.text("YOU GOT...", s.color),
                Component.text("THE " + s.name() + " STONE!", s.color),
                Title.Times.times(Duration.ofMillis(250), Duration.ofSeconds(5), Duration.ofMillis(750))));
        p.playSound(p, Sound.UI_TOAST_CHALLENGE_COMPLETE, 1, 1);
        sync(p);
    }

    private String raw(Player p) { return p.getPersistentDataContainer().get(stoneKey, PersistentDataType.STRING); }

    boolean isHeld(ItemStack i) {
        return i != null && i.hasItemMeta() && i.getItemMeta().getPersistentDataContainer().has(heldKey);
    }

    ItemStack godStone() {
        ItemStack item = new ItemStack(Material.NETHER_STAR);
        ItemMeta m = item.getItemMeta();
        m.displayName(Component.text("GOD STONE", NamedTextColor.WHITE));
        m.setCustomModelData(107);
        m.lore(List.of(Component.text("Right-click to absorb all 6 powers")));
        m.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, "GOD");
        item.setItemMeta(m);
        return item;
    }

    /** Makes the inventory show exactly the stone the player owns. */
    private void sync(Player p) {
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < inv.getSize(); i++) if (isHeld(inv.getItem(i))) inv.setItem(i, null);
        if (isHeld(p.getItemOnCursor())) p.setItemOnCursor(null);
        String v = raw(p);
        if (v == null) return;
        boolean god = v.equals("GOD");
        ItemStack item = new ItemStack(god ? Material.NETHER_STAR : Stone.valueOf(v).icon);
        ItemMeta m = item.getItemMeta();
        m.displayName(god ? Component.text("GOD STONE: " + stoneOf(p).name(), NamedTextColor.WHITE) : Stone.valueOf(v).label());
        m.setCustomModelData(god ? 107 : 101 + Stone.valueOf(v).ordinal());
        m.lore(List.of(Component.text(god ? "Right-click to switch power. Sneak + F to use" : "Sneak + F to use")));
        m.setEnchantmentGlintOverride(true);
        m.getPersistentDataContainer().set(heldKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(m);
        if (inv.firstEmpty() == -1) {
            p.getWorld().dropItemNaturally(p.getLocation(), inv.getItem(8));
            inv.setItem(8, item);
        } else inv.addItem(item);
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) {
        if (isHeld(e.getItemDrop().getItemStack())) e.setCancelled(true);
    }

    @EventHandler // the stone can move around your own inventory, but not into containers
    public void onClick(InventoryClickEvent e) {
        if (e.getView().getTopInventory().getType() == InventoryType.CRAFTING) return;
        ItemStack hot = e.getHotbarButton() >= 0 ? e.getWhoClicked().getInventory().getItem(e.getHotbarButton()) : null;
        boolean off = e.getClick() == org.bukkit.event.inventory.ClickType.SWAP_OFFHAND
                && isHeld(e.getWhoClicked().getInventory().getItemInOffHand());
        if (isHeld(e.getCurrentItem()) || isHeld(e.getCursor()) || isHeld(hot) || off) e.setCancelled(true);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (isHeld(e.getOldCursor())) e.setCancelled(true);
    }

    @EventHandler
    public void onFrame(PlayerInteractEntityEvent e) {
        if (isHeld(e.getPlayer().getInventory().getItem(e.getHand()))) e.setCancelled(true);
    }

    private void spin(Player p) {
        if (!spinning.add(p.getUniqueId())) return;
        Stone result = Stone.values()[ThreadLocalRandom.current().nextInt(6)];
        BossBar bar = getServer().createBossBar("INFINITY STONE WHEEL", BarColor.PURPLE, BarStyle.SEGMENTED_10);
        bar.addPlayer(p);
        bar.setProgress(1.0);
        wheelBars.put(p.getUniqueId(), bar);
        p.showTitle(Title.title(Component.text("THE INFINITY WHEEL", NamedTextColor.LIGHT_PURPLE),
                Component.text("Your stone is being chosen..."), Title.Times.times(Duration.ofMillis(200), Duration.ofMillis(900), Duration.ofMillis(100))));
        spinStep(p, result, 0);
    }

    private void spinStep(Player p, Stone result, int step) {
        if (!p.isOnline()) {
            spinning.remove(p.getUniqueId());
            BossBar bar = wheelBars.remove(p.getUniqueId()); if (bar != null) bar.removeAll();
            return;
        }
        if (step == 30) {
            spinning.remove(p.getUniqueId());
            BossBar bar = wheelBars.remove(p.getUniqueId()); if (bar != null) bar.removeAll();
            give(p, result);
            return;
        }
        Stone shown = Stone.values()[step % 6];
        BossBar bar = wheelBars.get(p.getUniqueId());
        if (bar != null) {
            bar.setTitle("✦  " + shown.name() + " STONE  ✦  •  THE WHEEL IS SLOWING");
            bar.setColor(switch (shown) {
                case SPACE -> BarColor.BLUE; case TIME -> BarColor.GREEN; case POWER -> BarColor.PURPLE;
                case MIND -> BarColor.YELLOW; case REALITY -> BarColor.RED; case SOUL -> BarColor.WHITE;
            });
            bar.setProgress(Math.max(.03, 1.0 - step / 30.0));
        }
        p.showTitle(Title.title(shown.label(), Component.text("The wheel is slowing..."),
                Title.Times.times(Duration.ZERO, Duration.ofMillis(450), Duration.ZERO)));
        p.playSound(p, Sound.UI_BUTTON_CLICK, 0.5f, 1.5f);
        long delay = 2 + step / 5;
        getServer().getScheduler().runTaskLater(this, () -> spinStep(p, result, step + 1), delay);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        String packUrl = getConfig().getString("resource-pack.url", "");
        String packHash = getConfig().getString("resource-pack.sha1", "");
        if (packUrl != null && !packUrl.isBlank()) p.setResourcePack(packUrl, packHash == null ? "" : packHash);
        clearSoul(p);
        sync(p);
        for (Stone s : Stone.values()) p.discoverRecipe(new NamespacedKey(this, s.name().toLowerCase()));
        if (!p.getPersistentDataContainer().has(spunKey))
            getServer().getScheduler().runTaskLater(this, () -> spin(p), 40);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Runnable show = hidden.get(e.getPlayer().getUniqueId());
        if (show != null) show.run();
        history.remove(e.getPlayer().getUniqueId());
        BossBar bar = wheelBars.remove(e.getPlayer().getUniqueId()); if (bar != null) bar.removeAll();
        spinning.remove(e.getPlayer().getUniqueId());
        clearSoul(e.getPlayer());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getPlayer();
        history.remove(p.getUniqueId());
        clearSoul(p);
        e.getDrops().removeIf(this::isHeld);
        if (e.getKeepInventory()) {
            PlayerInventory inv = p.getInventory();
            for (int i = 0; i < inv.getSize(); i++) if (isHeld(inv.getItem(i))) inv.setItem(i, null);
        }
        if (stoneOf(p) != null) {
            p.getPersistentDataContainer().remove(stoneKey);
            p.sendMessage(Component.text("You lost your stone. Craft one to get a power back.", NamedTextColor.RED));
        }
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) { history.remove(e.getPlayer().getUniqueId()); }

    @EventHandler
    public void onUseItem(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack item = e.getItem();
        if (item == null || !item.hasItemMeta()) return;
        Player user = e.getPlayer();
        if (isHeld(item)) {
            e.setCancelled(true);
            if ("GOD".equals(raw(user))) {
                Stone next = Stone.values()[(stoneOf(user).ordinal() + 1) % 6];
                user.getPersistentDataContainer().set(selectedKey, PersistentDataType.STRING, next.name());
                user.sendActionBar(next.label());
                sync(user);
            }
            return;
        }
        String v = item.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
        if (v == null) return;
        e.setCancelled(true);
        if (v.equals(raw(user))) { user.sendMessage("You already have this stone."); return; }
        item.setAmount(item.getAmount() - 1);
        if (v.equals("GOD")) {
            user.getPersistentDataContainer().set(stoneKey, PersistentDataType.STRING, "GOD");
            sync(user);
            user.showTitle(Title.title(Component.text("GOD STONE"), Component.text("All 6 powers are yours")));
        } else give(user, Stone.valueOf(v));
    }

    @EventHandler // stone items can't be used up in vanilla recipes
    public void onCraft(PrepareItemCraftEvent e) {
        for (ItemStack i : e.getInventory().getMatrix())
            if (i != null && i.hasItemMeta() && (i.getItemMeta().getPersistentDataContainer().has(itemKey) || isHeld(i)
                    || i.getItemMeta().getPersistentDataContainer().has(new NamespacedKey(this, "heart_piece"))))
                e.getInventory().setResult(null);
    }

    @EventHandler
    public void onAbility(PlayerSwapHandItemsEvent e) {
        Player p = e.getPlayer();
        Stone s = stoneOf(p);
        if (!p.isSneaking() || s == null) return;
        e.setCancelled(true);
        long now = System.currentTimeMillis(), ready = cooldowns.getOrDefault(p.getUniqueId() + s.name(), 0L);
        if (now < ready) {
            p.sendActionBar(Component.text("Cooldown: " + ((ready - now) / 1000 + 1) + "s"));
            return;
        }
        boolean used = cast(p, s);
        if (used) {
            abilityBurst(p, s);
            cooldowns.put(p.getUniqueId() + s.name(), now + s.cooldown * 1000L);
        }
        else p.sendActionBar(Component.text("Can't use that right now"));
    }

    boolean cast(Player p, Stone s) {
        if (items.isRooted(p)) return false; // no escaping a Frostbite arrow
        return switch (s) {
            case SPACE -> space(p);
            case TIME -> time(p);
            case POWER -> power(p);
            case MIND -> mind(p);
            case REALITY -> reality(p);
            case SOUL -> soul(p);
        };
    }

    private boolean space(Player p) {
        Location start = p.getLocation(), dest = null;
        Vector dir = start.getDirection();
        for (int i = 1; i <= 10; i++) {
            Location l = start.clone().add(dir.clone().multiply(i));
            if (!l.getBlock().isPassable() || !l.clone().add(0, 1, 0).getBlock().isPassable()) break;
            dest = l;
        }
        if (dest == null) return false;
        start.getWorld().spawnParticle(Particle.PORTAL, start.clone().add(0, 1, 0), 90, .7, 1, .7, .25);
        p.teleport(dest);
        dest.getWorld().spawnParticle(Particle.REVERSE_PORTAL, dest.clone().add(0, 1, 0), 90, .7, 1, .7, .2);
        dest.getWorld().spawnParticle(Particle.FLASH, dest.clone().add(0, 1, 0), 1);
        start.getWorld().playSound(start, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, .8f);
        dest.getWorld().playSound(dest, Sound.ENTITY_ENDERMAN_TELEPORT, 1.2f, 1.2f);
        return true;
    }

    private boolean time(Player p) {
        Deque<Snapshot> d = history.get(p.getUniqueId());
        if (d == null || d.isEmpty()) return false;
        Snapshot old = d.peekFirst();
        p.getWorld().spawnParticle(Particle.WAX_OFF, p.getLocation().add(0, 1, 0), 55, .5, .8, .5, .04);
        p.getWorld().spawnParticle(Particle.PORTAL, p.getLocation().add(0, 1, 0), 45, .5, .8, .5, .2);
        p.teleport(old.loc());
        p.getWorld().spawnParticle(Particle.WAX_ON, p.getLocation().add(0, 1, 0), 70, .6, .9, .6, .08);
        p.setHealth(Math.min(old.health(), p.getAttribute(Attribute.MAX_HEALTH).getValue()));
        p.setFallDistance(0);
        d.clear();
        return true;
    }

    private boolean power(Player p) {
        List<Player> targets = new ArrayList<>(p.getLocation().getNearbyPlayers(7));
        targets.remove(p);
        if (targets.isEmpty()) return false;
        targets.forEach(t -> {
            t.setVelocity(new Vector(0, 1.3, 0));
            t.getWorld().spawnParticle(Particle.ELECTRIC_SPARK, t.getLocation().add(0, 1, 0), 28, .45, .65, .45, .12);
        });
        p.getWorld().spawnParticle(Particle.EXPLOSION, p.getLocation().add(0, 1, 0), 2, .2, .2, .2, .01);
        getServer().getScheduler().runTaskLater(this,
                () -> targets.forEach(t -> t.setVelocity(new Vector(0, -2.5, 0))), 20);
        return true;
    }

    private Player lookingAt(Player p) {
        return p.getTargetEntity(20) instanceof Player t ? t : null;
    }

    private boolean mind(Player p) {
        Player t = lookingAt(p);
        if (t == null) return false;
        Location a = p.getLocation(), b = t.getLocation();
        p.getWorld().spawnParticle(Particle.ENCHANT, a.clone().add(0, 1, 0), 60, .6, .8, .6, .3);
        t.getWorld().spawnParticle(Particle.ENCHANT, b.clone().add(0, 1, 0), 60, .6, .8, .6, .3);
        p.teleport(b);
        t.teleport(a);
        List<ItemStack> bar = new ArrayList<>();
        for (int i = 0; i < 9; i++) bar.add(t.getInventory().getItem(i));
        Collections.shuffle(bar);
        for (int i = 0; i < 9; i++) t.getInventory().setItem(i, bar.get(i));
        return true;
    }

    private boolean reality(Player p) {
        UUID id = p.getUniqueId();
        if (hidden.containsKey(id)) return false;
        p.getWorld().spawnParticle(Particle.REVERSE_PORTAL, p.getLocation().add(0, 1, 0), 85, .7, 1, .7, .18);
        ArmorStand decoy = p.getWorld().spawn(p.getLocation(), ArmorStand.class, a -> {
            a.setPersistent(false);
            a.setArms(true);
            a.getEquipment().setArmorContents(p.getInventory().getArmorContents());
            a.customName(p.displayName());
            a.setCustomNameVisible(true);
        });
        getServer().getOnlinePlayers().forEach(o -> { if (o != p) o.hidePlayer(this, p); });
        Runnable[] show = new Runnable[1];
        show[0] = () -> {
            if (!hidden.remove(id, show[0])) return;
            getServer().getOnlinePlayers().forEach(o -> o.showPlayer(this, p));
            decoy.remove();
        };
        hidden.put(id, show[0]);
        if (isEnabled()) getServer().getScheduler().runTaskLater(this, show[0], 160);
        return true;
    }

    @EventHandler // no taking armour off the decoy
    public void onStand(PlayerArmorStandManipulateEvent e) {
        if (!e.getRightClicked().isPersistent()) e.setCancelled(true);
    }

    private boolean soul(Player p) {
        Player t = lookingAt(p);
        if (t == null) return false;
        clearSoul(p);
        clearSoul(t);
        modify(t, -6);
        modify(p, 6);
        p.getWorld().spawnParticle(Particle.SOUL, p.getLocation().add(0, 1, 0), 45, .5, .7, .5, .08);
        t.getWorld().spawnParticle(Particle.SOUL_FIRE_FLAME, t.getLocation().add(0, 1, 0), 45, .5, .7, .5, .08);
        getServer().getScheduler().runTaskLater(this, () -> { clearSoul(t); clearSoul(p); }, 600);
        return true;
    }

    private void modify(Player p, double amount) {
        AttributeInstance hp = p.getAttribute(Attribute.MAX_HEALTH);
        hp.addTransientModifier(new AttributeModifier(soulKey, amount, AttributeModifier.Operation.ADD_NUMBER));
        if (p.getHealth() > hp.getValue()) p.setHealth(hp.getValue());
    }

    private void clearSoul(Player p) {
        p.getAttribute(Attribute.MAX_HEALTH).removeModifier(soulKey);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length != 2) return false;
        Player p = getServer().getPlayerExact(args[0]);
        if (p == null) { sender.sendMessage("Player not online."); return true; }
        switch (args[1].toLowerCase()) {
            case "spin" -> spin(p);
            case "none" -> { p.getPersistentDataContainer().remove(stoneKey); sync(p); }
            default -> {
                try { give(p, Stone.valueOf(args[1].toUpperCase())); }
                catch (IllegalArgumentException ex) { return false; }
            }
        }
        return true;
    }

    public ItemStack godStone() {
        ItemStack item = new ItemStack(Material.NETHER_STAR);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text("GOD STONE", NamedTextColor.WHITE));
        meta.setCustomModelData(107);
        meta.lore(List.of(Component.text("Right-click to absorb all 6 powers")));
        meta.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, "GOD");
        item.setItemMeta(meta);
        return item;
    }

    public ItemStack relicItem(int index) {
        Material[] materials = {Material.NETHERITE_AXE, Material.MACE, Material.NETHERITE_SWORD, Material.BOW, Material.NETHERITE_CHESTPLATE, Material.BREEZE_ROD};
        String[] names = {"Butcher's Cleaver", "Giant's Fist", "Ember Blade", "Frostbite Bow", "Phantom Cloak", "God's Gauntlet"};
        String[] lore = {"Kills give you 5s of Strength", "Hits launch nearby players", "Right-click to shoot a fireball", "Arrows freeze their target", "Speed burst at low health", "A relic of the final boss"};
        String[] keys = {"CLEAVER", "FIST", "EMBER", "FROSTBOW", "CLOAK", "GAUNTLET"};
        int i = Math.max(0, Math.min(index, materials.length - 1));
        ItemStack item = new ItemStack(materials[i]);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text(names[i], NamedTextColor.LIGHT_PURPLE));
        meta.setCustomModelData(201 + i);
        meta.lore(List.of(Component.text(lore[i])));
        meta.setUnbreakable(true);
        meta.getPersistentDataContainer().set(new NamespacedKey(this, "relic"), PersistentDataType.STRING, keys[i]);
        item.setItemMeta(meta);
        return item;
    }
}
