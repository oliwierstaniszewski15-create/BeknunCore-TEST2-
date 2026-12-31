package pl.olicraft.core;

import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import pl.olicraft.core.ranks.RankManager;

import java.io.File;
import java.sql.*;
import java.time.*;
import java.util.*;

/** Twenty-day consecutive calendar streak rewards. */
public final class DailyRewardsManager implements Listener, AutoCloseable {
    private static final String TITLE = ChatColor.DARK_AQUA + "Daily Rewards";
    private final JavaPlugin plugin;
    private final RankManager ranks;
    private final Connection db;
    private final Map<UUID, Inventory> openMenus = new HashMap<>();

    public DailyRewardsManager(JavaPlugin plugin, File database, RankManager ranks) throws SQLException {
        this.plugin = plugin;
        this.ranks = ranks;
        this.db = DriverManager.getConnection("jdbc:sqlite:" + database.getAbsolutePath());
        try (Statement s = db.createStatement()) {
            s.executeUpdate("CREATE TABLE IF NOT EXISTS daily_rewards(uuid TEXT PRIMARY KEY,last_claim TEXT NOT NULL,streak INTEGER NOT NULL)");
        }
        addDefaults();
    }

    private void addDefaults() {
        String[][] defaults = {
            {"ITEM:BREAD:16"}, {"ITEM:IRON_INGOT:8"}, {"ITEM:GOLD_INGOT:4"}, {"ITEM:COOKED_BEEF:16"},
            {"ITEM:ARROW:32"}, {"ITEM:EMERALD:3"}, {"VOUCHER:VIP:3"}, {"ITEM:DIAMOND:1"},
            {"ITEM:GOLDEN_APPLE:2"}, {"ITEM:EXPERIENCE_BOTTLE:16"}, {"ITEM:OBSIDIAN:16"}, {"ITEM:ENDER_PEARL:4"},
            {"ITEM:DIAMOND:3"}, {"ITEM:ENCHANTED_BOOK:1"}, {"ITEM:GOLDEN_APPLE:4"}, {"ITEM:DIAMOND_BLOCK:1"},
            {"ITEM:ENDER_PEARL:8"}, {"ITEM:ENCHANTED_GOLDEN_APPLE:1"}, {"ITEM:NETHERITE_INGOT:1"},
            {"ITEM:ENCHANTED_GOLDEN_APPLE:3", "ITEM:DIAMOND_BLOCK:3", "ITEM:NETHERITE_INGOT:2"}
        };
        boolean changed = false;
        for (int i = 0; i < defaults.length; i++) {
            String path = "daily-rewards.days." + (i + 1);
            if (!plugin.getConfig().contains(path)) { plugin.getConfig().set(path, Arrays.asList(defaults[i])); changed = true; }
        }
        if (changed) plugin.saveConfig();
    }

    public void open(Player player) {
        Inventory inv = Bukkit.createInventory(null, 27, TITLE);
        LocalDate today = LocalDate.now(ZoneId.systemDefault());
        ClaimState state = read(player.getUniqueId());
        int streak = effectiveStreak(state, today);
        boolean claimedToday = state.lastClaim().equals(today.toString());
        int displayStreak = !claimedToday && streak >= 20 ? 0 : streak;
        for (int day = 1; day <= 20; day++) {
            Material mat;
            String label;
            List<String> lore = new ArrayList<>();
            if (day < displayStreak || (claimedToday && day <= displayStreak)) { mat = Material.LIME_STAINED_GLASS_PANE; label = ChatColor.GREEN + "Dzień " + day + " – odebrano"; }
            else if (day == (claimedToday ? displayStreak : displayStreak + 1)) { mat = claimedToday ? Material.LIME_STAINED_GLASS_PANE : Material.YELLOW_STAINED_GLASS_PANE; label = ChatColor.YELLOW + "Dzień " + day + (claimedToday ? " – odebrano" : " – odbierz"); }
            else { mat = Material.GRAY_STAINED_GLASS_PANE; label = ChatColor.GRAY + "Dzień " + day + " – zablokowany"; }
            List<String> preview = plugin.getConfig().getStringList("daily-rewards.days." + day);
            for (String reward : preview) lore.add(ChatColor.WHITE + "• " + describeReward(reward));
            if (preview.isEmpty()) lore.add(ChatColor.RED + "Brak skonfigurowanej nagrody");
            inv.setItem(day - 1, named(mat, label, lore));
        }
        inv.setItem(22, named(claimedToday ? Material.MINECART : Material.CHEST,
                claimedToday ? ChatColor.GREEN + "Dzisiejsza nagroda odebrana" : ChatColor.GOLD + "Odbierz dzisiejszą nagrodę",
                List.of(ChatColor.GRAY + "Seria: " + displayStreak + "/20", ChatColor.GRAY + "Nagrody resetują się po opuszczeniu całego dnia.")));
        inv.setItem(26, named(Material.BOOK, ChatColor.AQUA + "Twoja seria: " + displayStreak + "/20", List.of(ChatColor.GRAY + "Jedna nagroda na dzień kalendarzowy.")));
        openMenus.put(player.getUniqueId(), inv);
        player.openInventory(inv);
    }

    @EventHandler public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Inventory expected = openMenus.get(player.getUniqueId());
        if (expected == null || event.getView().getTopInventory() != expected) return;
        event.setCancelled(true);
        if (event.getClickedInventory() != expected) return;
        if (event.getRawSlot() != 22) return;
        claim(player);
    }

    @EventHandler public void onDrag(InventoryDragEvent event) {
        if (event.getWhoClicked() instanceof Player p && openMenus.containsKey(p.getUniqueId()) && event.getView().getTopInventory() == openMenus.get(p.getUniqueId())) event.setCancelled(true);
    }

    @EventHandler public void onClose(org.bukkit.event.inventory.InventoryCloseEvent event) {
        if (event.getPlayer() instanceof Player p && openMenus.get(p.getUniqueId()) == event.getInventory()) openMenus.remove(p.getUniqueId());
    }

    private void claim(Player player) {
        LocalDate today = LocalDate.now(ZoneId.systemDefault());
        ClaimState old = read(player.getUniqueId());
        if (old.lastClaim().equals(today.toString())) { player.sendMessage(ChatColor.RED + "Dzisiejsza nagroda została już odebrana."); return; }
        int streak = effectiveStreak(old, today) + 1;
        if (streak > 20) streak = 1;
        List<String> rewards = plugin.getConfig().getStringList("daily-rewards.days." + streak);
        if (rewards.isEmpty()) { player.sendMessage(ChatColor.RED + "Brak nagrody skonfigurowanej dla dnia " + streak + "."); return; }
        try {
            for (String reward : rewards) giveReward(player, reward);
            try (PreparedStatement p = db.prepareStatement("INSERT OR REPLACE INTO daily_rewards(uuid,last_claim,streak) VALUES(?,?,?)")) {
                p.setString(1, player.getUniqueId().toString()); p.setString(2, today.toString()); p.setInt(3, streak); p.executeUpdate();
            }
            player.sendMessage(ChatColor.GREEN + "Odebrano Daily Reward – dzień " + streak + "/20!");
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.2f);
            open(player);
        } catch (Exception ex) {
            plugin.getLogger().warning("Daily reward claim failed for " + player.getName() + ": " + ex.getMessage());
            player.sendMessage(ChatColor.RED + "Nie udało się odebrać nagrody. Spróbuj ponownie.");
        }
    }

    private void giveReward(Player player, String spec) {
        String[] parts = spec.split(":");
        if (parts.length == 3 && parts[0].equalsIgnoreCase("VOUCHER")) {
            RankManager.Rank rank = RankManager.Rank.valueOf(parts[1].toUpperCase(Locale.ROOT));
            ItemStack voucher = ranks.voucher(rank, Integer.parseInt(parts[2]));
            Map<Integer, ItemStack> overflow = player.getInventory().addItem(voucher);
            overflow.values().forEach(item -> player.getWorld().dropItemNaturally(player.getLocation(), item));
            return;
        }
        if (parts.length != 3 || !parts[0].equalsIgnoreCase("ITEM")) throw new IllegalArgumentException("Nieprawidłowa nagroda: " + spec);
        Material material = Material.valueOf(parts[1].toUpperCase(Locale.ROOT));
        int amount = Integer.parseInt(parts[2]);
        if (amount < 1) throw new IllegalArgumentException("Ilość nagrody musi być dodatnia.");
        Map<Integer, ItemStack> overflow = player.getInventory().addItem(new ItemStack(material, amount));
        overflow.values().forEach(item -> player.getWorld().dropItemNaturally(player.getLocation(), item));
    }

    private record ClaimState(String lastClaim, int streak) {}
    private ClaimState read(UUID uuid) {
        try (PreparedStatement p = db.prepareStatement("SELECT last_claim,streak FROM daily_rewards WHERE uuid=?")) {
            p.setString(1, uuid.toString());
            try (ResultSet r = p.executeQuery()) { return r.next() ? new ClaimState(r.getString(1), r.getInt(2)) : new ClaimState("", 0); }
        } catch (SQLException ex) { plugin.getLogger().warning("Daily reward state read failed: " + ex.getMessage()); return new ClaimState("", 0); }
    }

    private int effectiveStreak(ClaimState state, LocalDate today) {
        if (state.lastClaim().isEmpty()) return 0;
        try { LocalDate last = LocalDate.parse(state.lastClaim()); if (last.equals(today) || last.equals(today.minusDays(1))) return state.streak(); }
        catch (DateTimeException ignored) { }
        return 0;
    }

    private String describeReward(String spec) {
        String[] parts = spec.split(":");
        try {
            if (parts.length == 3 && parts[0].equalsIgnoreCase("VOUCHER"))
                return "Voucher " + parts[1].toUpperCase(Locale.ROOT) + " – " + parts[2] + " dni";
            if (parts.length == 3 && parts[0].equalsIgnoreCase("ITEM"))
                return parts[2] + "x " + Material.valueOf(parts[1].toUpperCase(Locale.ROOT)).name().toLowerCase(Locale.ROOT).replace('_', ' ');
        } catch (Exception ignored) { }
        return "Nieprawidłowa nagroda";
    }

    private ItemStack named(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material); ItemMeta meta = item.getItemMeta(); meta.setDisplayName(name); meta.setLore(lore); item.setItemMeta(meta); return item;
    }

    @Override public void close() { try { db.close(); } catch (SQLException ignored) { } openMenus.clear(); }
}
