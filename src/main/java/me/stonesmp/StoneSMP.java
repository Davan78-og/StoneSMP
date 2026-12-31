package me.stonesmp;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.*;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

public final class StoneSMP extends JavaPlugin implements Listener {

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

    private NamespacedKey stoneKey, spunKey, itemKey, soulKey;
    private final Map<UUID, Long> cooldowns = new HashMap<>();
    private final Map<UUID, Deque<Snapshot>> history = new HashMap<>();
    private final Set<UUID> spinning = new HashSet<>();
    private final Map<UUID, Runnable> hidden = new HashMap<>();

    record Snapshot(Location loc, double health) {}

    @Override
    public void onEnable() {
        stoneKey = new NamespacedKey(this, "stone");
        spunKey = new NamespacedKey(this, "spun");
        itemKey = new NamespacedKey(this, "item");
        soulKey = new NamespacedKey(this, "soul");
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
    }

    @Override
    public void onDisable() {
        new ArrayList<>(hidden.values()).forEach(Runnable::run);
        getServer().getOnlinePlayers().forEach(this::clearSoul);
    }

    private void addRecipe(Stone s) {
        ItemStack item = new ItemStack(s.icon);
        ItemMeta m = item.getItemMeta();
        m.displayName(s.label());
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
        return v == null ? null : Stone.valueOf(v);
    }

    private void give(Player p, Stone s) {
        p.getPersistentDataContainer().set(stoneKey, PersistentDataType.STRING, s.name());
        p.getPersistentDataContainer().set(spunKey, PersistentDataType.BYTE, (byte) 1);
        p.showTitle(Title.title(s.label(), Component.text("Sneak + F to use")));
        p.playSound(p, Sound.UI_TOAST_CHALLENGE_COMPLETE, 1, 1);
    }

    private void spin(Player p) {
        if (!spinning.add(p.getUniqueId())) return;
        Stone result = Stone.values()[ThreadLocalRandom.current().nextInt(6)];
        spinStep(p, result, 0);
    }

    private void spinStep(Player p, Stone result, int step) {
        if (!p.isOnline()) { spinning.remove(p.getUniqueId()); return; }
        if (step == 30) { spinning.remove(p.getUniqueId()); give(p, result); return; }
        p.showTitle(Title.title(Stone.values()[step % 6].label(), Component.text("Spinning..."),
                Title.Times.times(Duration.ZERO, Duration.ofSeconds(1), Duration.ZERO)));
        p.playSound(p, Sound.UI_BUTTON_CLICK, 0.5f, 1.5f);
        long delay = 2 + step / 5; // wheel slows down
        getServer().getScheduler().runTaskLater(this, () -> spinStep(p, result, step + 1), delay);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        clearSoul(p);
        for (Stone s : Stone.values()) p.discoverRecipe(new NamespacedKey(this, s.name().toLowerCase()));
        if (!p.getPersistentDataContainer().has(spunKey))
            getServer().getScheduler().runTaskLater(this, () -> spin(p), 40);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Runnable show = hidden.get(e.getPlayer().getUniqueId());
        if (show != null) show.run();
        history.remove(e.getPlayer().getUniqueId());
        clearSoul(e.getPlayer());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getPlayer();
        history.remove(p.getUniqueId());
        clearSoul(p);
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
        String v = item.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
        if (v == null) return;
        e.setCancelled(true);
        Stone s = Stone.valueOf(v);
        if (stoneOf(e.getPlayer()) == s) { e.getPlayer().sendMessage("You already have this stone."); return; }
        item.setAmount(item.getAmount() - 1);
        give(e.getPlayer(), s);
    }

    @EventHandler // stone items can't be used up in vanilla recipes
    public void onCraft(PrepareItemCraftEvent e) {
        for (ItemStack i : e.getInventory().getMatrix())
            if (i != null && i.hasItemMeta() && i.getItemMeta().getPersistentDataContainer().has(itemKey))
                e.getInventory().setResult(null);
    }

    @EventHandler
    public void onAbility(PlayerSwapHandItemsEvent e) {
        Player p = e.getPlayer();
        Stone s = stoneOf(p);
        if (!p.isSneaking() || s == null) return;
        e.setCancelled(true);
        long now = System.currentTimeMillis(), ready = cooldowns.getOrDefault(p.getUniqueId(), 0L);
        if (now < ready) {
            p.sendActionBar(Component.text("Cooldown: " + ((ready - now) / 1000 + 1) + "s"));
            return;
        }
        boolean used = switch (s) {
            case SPACE -> space(p);
            case TIME -> time(p);
            case POWER -> power(p);
            case MIND -> mind(p);
            case REALITY -> reality(p);
            case SOUL -> soul(p);
        };
        if (used) cooldowns.put(p.getUniqueId(), now + s.cooldown * 1000L);
        else p.sendActionBar(Component.text("Can't use that right now"));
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
        p.teleport(dest);
        start.getWorld().createExplosion(start, 3f, false, false, p);
        return true;
    }

    private boolean time(Player p) {
        Deque<Snapshot> d = history.get(p.getUniqueId());
        if (d == null || d.isEmpty()) return false;
        Snapshot old = d.peekFirst();
        p.teleport(old.loc());
        p.setHealth(Math.min(old.health(), p.getAttribute(Attribute.MAX_HEALTH).getValue()));
        p.setFallDistance(0);
        d.clear();
        return true;
    }

    private boolean power(Player p) {
        List<Player> targets = new ArrayList<>(p.getLocation().getNearbyPlayers(7));
        targets.remove(p);
        if (targets.isEmpty()) return false;
        targets.forEach(t -> t.setVelocity(new Vector(0, 1.3, 0)));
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
            case "none" -> p.getPersistentDataContainer().remove(stoneKey);
            default -> {
                try { give(p, Stone.valueOf(args[1].toUpperCase())); }
                catch (IllegalArgumentException ex) { return false; }
            }
        }
        return true;
    }
}
