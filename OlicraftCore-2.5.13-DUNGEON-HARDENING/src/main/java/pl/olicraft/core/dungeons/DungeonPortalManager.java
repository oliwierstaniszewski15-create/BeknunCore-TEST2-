package pl.olicraft.core.dungeons;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.HeightMap;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/** Natural portal spawner for the Olicraft dungeon system. */
public final class DungeonPortalManager implements Listener {
    private static final List<String> TIERS = List.of("F", "E", "B", "A", "S", "S+");
    private final JavaPlugin plugin;
    private final Random random = new Random();
    private final Map<String, ActivePortal> portals = new ConcurrentHashMap<>();
    // Generated dungeon footprints remain reserved after completion and across restarts.
    private final List<Location> reservedDungeonOrigins = new ArrayList<>();
    private BukkitTask spawnTask;
    public interface PortalHandler { boolean start(Player player, String tier, Location entrance); }
    private PortalHandler portalHandler;

    public void setPortalHandler(PortalHandler handler) { this.portalHandler = handler; }

    private record ActivePortal(String tier, Location base, BlockState originalBase,
                                BlockState originalTop, long expiresAtMillis) { }

    /** Read-only portal information used by the dungeon scroll selection menu. */
    public record PortalDestination(String key, String tier, Location entrance, long expiresAtMillis) { }

    public List<PortalDestination> activeDestinations() {
        long now = System.currentTimeMillis();
        return portals.values().stream()
                .filter(p -> p.expiresAtMillis() > now)
                .sorted(Comparator.comparing((ActivePortal p) -> p.tier()).thenComparingInt(p -> p.base().getBlockX()))
                .map(p -> new PortalDestination(key(p.base()), p.tier(), p.base().clone(), p.expiresAtMillis()))
                .toList();
    }

    /** Returns a safe standing position just in front of the portal, facing its marker. */
    public Location approachLocation(String portalKey) {
        ActivePortal portal = portals.get(portalKey);
        if (portal == null || portal.expiresAtMillis() <= System.currentTimeMillis()) return null;
        Location base = portal.base();
        // Portal markers are placed one block above the exposed floor. Stand two blocks
        // south of the marker so the player arrives before the entrance, not inside it.
        Location approach = base.clone().add(0.5, 0.0, 2.5);
        approach.setYaw(180.0f);
        approach.setPitch(0.0f);
        if (!approach.getBlock().isPassable() || !approach.clone().add(0, 1, 0).getBlock().isPassable()) return null;
        return approach;
    }

    public boolean isActive(String portalKey) {
        ActivePortal portal = portals.get(portalKey);
        return portal != null && portal.expiresAtMillis() > System.currentTimeMillis();
    }

    public DungeonPortalManager(JavaPlugin plugin) {
        this.plugin = plugin;
        loadReservedDungeonOrigins();
    }

    private void loadReservedDungeonOrigins() {
        for (String value : plugin.getConfig().getStringList("dungeons.reserved-builds")) {
            String[] parts = value.split(":", 4);
            if (parts.length != 4) continue;
            World world = Bukkit.getWorld(parts[0]);
            if (world == null) continue;
            try {
                reservedDungeonOrigins.add(new Location(world, Integer.parseInt(parts[1]),
                        Integer.parseInt(parts[2]), Integer.parseInt(parts[3])));
            } catch (NumberFormatException ignored) {
                plugin.getLogger().warning("Pominięto błędny zapis zajętego lochu: " + value);
            }
        }
    }

    /** Reserves the full generated footprint; reservations survive restarts. */
    public synchronized boolean reserveDungeonArea(Location origin) {
        if (origin == null || origin.getWorld() == null || isNearReservedDungeon(origin)) return false;
        Location block = origin.getBlock().getLocation();
        reservedDungeonOrigins.add(block);
        List<String> saved = new ArrayList<>(plugin.getConfig().getStringList("dungeons.reserved-builds"));
        String encoded = block.getWorld().getName() + ":" + block.getBlockX() + ":"
                + block.getBlockY() + ":" + block.getBlockZ();
        if (!saved.contains(encoded)) saved.add(encoded);
        plugin.getConfig().set("dungeons.reserved-builds", saved);
        plugin.saveConfig();
        return true;
    }

    public synchronized void releaseDungeonReservation(Location origin) {
        if (origin == null || origin.getWorld() == null) return;
        String encoded = origin.getWorld().getName() + ":" + origin.getBlockX() + ":"
                + origin.getBlockY() + ":" + origin.getBlockZ();
        reservedDungeonOrigins.removeIf(loc -> key(loc).equals(key(origin)));
        List<String> saved = new ArrayList<>(plugin.getConfig().getStringList("dungeons.reserved-builds"));
        saved.remove(encoded);
        plugin.getConfig().set("dungeons.reserved-builds", saved);
        plugin.saveConfig();
    }

    public synchronized boolean isInsideReservedDungeon(Location location) {
        if (location == null || location.getWorld() == null) return false;
        for (Location origin : reservedDungeonOrigins) {
            if (!origin.getWorld().equals(location.getWorld())) continue;
            int dx = location.getBlockX() - origin.getBlockX();
            int dy = location.getBlockY() - origin.getBlockY();
            int dz = location.getBlockZ() - origin.getBlockZ();
            if (dx >= -16 && dx <= 80 && dy >= 0 && dy <= 15 && dz >= -16 && dz <= 16) return true;
        }
        return false;
    }

    private boolean isNearReservedDungeon(Location loc) {
        double minDistanceSquared = 120.0 * 120.0;
        for (Location reserved : reservedDungeonOrigins) {
            if (reserved.getWorld().equals(loc.getWorld()) && reserved.distanceSquared(loc) < minDistanceSquared)
                return true;
        }
        return false;
    }

    public void start() {
        if (!plugin.getConfig().getBoolean("dungeons.auto-spawn.enabled", true)) return;
        long intervalMinutes = Math.max(1L, plugin.getConfig().getLong("dungeons.auto-spawn.interval-minutes", 10L));
        long intervalTicks = intervalMinutes * 60L * 20L;
        // First natural batch appears after one full interval, not instantly on server startup.
        spawnTask = Bukkit.getScheduler().runTaskTimer(plugin, this::spawnCycle, intervalTicks, intervalTicks);
        plugin.getLogger().info("Naturalne lochy: " + plugin.getConfig().getInt("dungeons.auto-spawn.count-per-cycle", 2)
                + " co " + intervalMinutes + " min; swiat=" + plugin.getConfig().getString("dungeons.auto-spawn.world", "world_nether"));
    }

    public void stop() {
        if (spawnTask != null) {
            spawnTask.cancel();
            spawnTask = null;
        }
        for (ActivePortal portal : new ArrayList<>(portals.values())) removePortal(portal);
        portals.clear();
    }

    private void spawnCycle() {
        if (!plugin.getConfig().getBoolean("dungeons.auto-spawn.enabled", true)) return;
        if (Bukkit.getOnlinePlayers().isEmpty()) return;
        World world = Bukkit.getWorld(plugin.getConfig().getString("dungeons.auto-spawn.world", "world_nether"));
        if (world == null) {
            plugin.getLogger().warning("Nie znaleziono swiata Nether dla naturalnego spawnowania lochow.");
            return;
        }

        int count = Math.max(1, plugin.getConfig().getInt("dungeons.auto-spawn.count-per-cycle", 2));
        int placed = 0;
        for (int i = 0; i < count; i++) {
            ActivePortal portal = tryCreatePortal(world);
            if (portal != null) {
                portals.put(key(portal.base()), portal);
                scheduleExpiry(portal);
                placed++;
            }
        }
        if (placed > 0) {
            Bukkit.broadcastMessage(color("&8[&bOlicraft&8] &dPojawily sie &e" + placed
                    + " &dnowe lochy w Netherze! &7Wpisz &f/dungeon coordinats &7aby znalezc wejscia."));
        }
    }

    private ActivePortal tryCreatePortal(World world) {
        WorldBorder border = world.getWorldBorder();
        Location center = border.getCenter();
        double half = Math.max(1.0, border.getSize() / 2.0
                - Math.max(2, plugin.getConfig().getInt("dungeons.auto-spawn.border-margin", 8)));
        int attempts = Math.max(10, plugin.getConfig().getInt("dungeons.auto-spawn.attempts-per-portal", 100));

        for (int attempt = 0; attempt < attempts; attempt++) {
            int x = (int) Math.floor(center.getX() + (random.nextDouble() * 2.0 - 1.0) * half);
            int z = (int) Math.floor(center.getZ() + (random.nextDouble() * 2.0 - 1.0) * half);
            Location base = findOpenSurface(world, x, z);
            if (base == null || !insideDungeonBorder(border, base) || tooCloseToAnother(base)
                    || !isSafeBuildFootprint(base)) continue;

            Block baseBlock = base.getBlock();
            Block topBlock = base.clone().add(0, 1, 0).getBlock();
            BlockState oldBase = baseBlock.getState();
            BlockState oldTop = topBlock.getState();
            baseBlock.setType(Material.CRYING_OBSIDIAN, false);
            topBlock.setType(Material.PURPLE_STAINED_GLASS, false);

            String tier = TIERS.get(random.nextInt(TIERS.size()));
            long lifetime = Math.max(1L, plugin.getConfig().getLong("dungeons.auto-spawn.lifetime-minutes", 60L));
            return new ActivePortal(tier, base.clone(), oldBase, oldTop,
                    System.currentTimeMillis() + lifetime * 60_000L);
        }
        plugin.getLogger().warning("Nie udalo sie znalezc bezpiecznego miejsca na portal lochu w Netherze.");
        return null;
    }

    /**
     * The generator clears a 97x33x16 volume. Only allow natural Nether terrain or air
     * inside that volume, so a random portal cannot erase player builds or containers.
     */
    private boolean isSafeBuildFootprint(Location origin) {
        World world = origin.getWorld();
        int ox = origin.getBlockX(), oy = origin.getBlockY(), oz = origin.getBlockZ();
        for (int x = ox - 16; x <= ox + 80; x++) {
            for (int z = oz - 16; z <= oz + 16; z++) {
                for (int y = oy; y <= oy + 15; y++) {
                    Material type = world.getBlockAt(x, y, z).getType();
                    if (type.isAir() || type == Material.LAVA) continue;
                    if (!isNaturalNetherMaterial(type)) return false;
                }
            }
        }
        return true;
    }

    private boolean isNaturalNetherMaterial(Material type) {
        return switch (type) {
            case NETHERRACK, BASALT, POLISHED_BASALT, BLACKSTONE, SOUL_SAND, SOUL_SOIL,
                    GRAVEL, NETHER_GOLD_ORE, NETHER_QUARTZ_ORE, ANCIENT_DEBRIS, MAGMA_BLOCK,
                    GLOWSTONE, SHROOMLIGHT, CRIMSON_NYLIUM, WARPED_NYLIUM, NETHER_WART_BLOCK,
                    WARPED_WART_BLOCK, CRIMSON_STEM, WARPED_STEM, CRIMSON_HYPHAE,
                    WARPED_HYPHAE, NETHER_SPROUTS, TWISTING_VINES, WEEPING_VINES,
                    FIRE, SOUL_FIRE -> true;
            default -> false;
        };
    }

    /** Finds the uppermost exposed solid floor in a column, avoiding Nether roof and caves. */
    private Location findOpenSurface(World world, int x, int z) {
        // Nether roof is usually bedrock. Search downward from the height map for
        // the first genuinely open, non-bedrock floor, with a bounded scan.
        int top = Math.min(world.getMaxHeight() - 5,
                world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES));
        int bottom = Math.max(world.getMinHeight() + 5, top - 160);
        for (int y = top; y >= bottom; y--) {
            Block floor = world.getBlockAt(x, y, z);
            if (!floor.getType().isSolid() || floor.isLiquid() || floor.getType() == Material.BEDROCK) continue;
            Block feet = world.getBlockAt(x, y + 1, z);
            if (!feet.isPassable() || feet.isLiquid()) continue;
            boolean openColumn = true;
            for (int dy = 2; dy <= 10; dy++) {
                Block clearance = world.getBlockAt(x, y + dy, z);
                if (!clearance.isPassable() || clearance.isLiquid()) { openColumn = false; break; }
            }
            if (!openColumn) continue;
            if (feet.getType() == Material.FIRE || feet.getType() == Material.SOUL_FIRE
                    || feet.getType() == Material.LAVA || floor.getType() == Material.MAGMA_BLOCK) continue;
            return new Location(world, x + 0.5, y + 1.0, z + 0.5);
        }
        return null;
    }

    private boolean insideDungeonBorder(WorldBorder border, Location loc) {
        // The fixed dungeon extends 16 blocks west, 80 east and 16 blocks north/south.
        // Keep the entire build footprint inside the border, not just the portal block.
        double half = border.getSize() / 2.0;
        Location center = border.getCenter();
        double dx = loc.getX() - center.getX();
        double dz = loc.getZ() - center.getZ();
        double margin = Math.max(2, plugin.getConfig().getInt("dungeons.auto-spawn.border-margin", 8));
        return dx >= -half + 16 + margin && dx <= half - 80 - margin
                && dz >= -half + 16 + margin && dz <= half - 16 - margin;
    }

    private boolean tooCloseToAnother(Location loc) {
        if (isNearReservedDungeon(loc)) return true;
        double minDistanceSquared = 120.0 * 120.0;
        for (ActivePortal portal : portals.values()) {
            if (portal.base().getWorld().equals(loc.getWorld())
                    && portal.base().distanceSquared(loc) < minDistanceSquared) return true;
        }
        return false;
    }

    private void scheduleExpiry(ActivePortal portal) {
        long delay = Math.max(1L, (portal.expiresAtMillis() - System.currentTimeMillis()) / 50L);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            String key = key(portal.base());
            ActivePortal current = portals.get(key);
            if (current == portal) {
                portals.remove(key);
                removePortal(portal);
                Bukkit.broadcastMessage(color("&8[&bOlicraft&8] &7Wejscie do lochu &e" + portal.tier() + " &7zniknelo."));
            }
        }, delay);
    }

    private void removePortal(ActivePortal portal) {
        Block base = portal.base().getBlock();
        Block top = portal.base().clone().add(0, 1, 0).getBlock();
        // Restore only if the marker is still ours; never overwrite a player's later build.
        if (base.getType() == Material.CRYING_OBSIDIAN) portal.originalBase().update(true, false);
        if (top.getType() == Material.PURPLE_STAINED_GLASS) portal.originalTop().update(true, false);
    }


    @EventHandler
    public void onPortalUse(PlayerInteractEvent event) {
        if (event.isCancelled()) return;
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getClickedBlock() == null || portalHandler == null) return;
        Location clicked = event.getClickedBlock().getLocation();
        for (ActivePortal portal : new ArrayList<>(portals.values())) {
            Location base = portal.base();
            boolean match = clicked.getWorld().equals(base.getWorld()) && clicked.getBlockX() == base.getBlockX()
                    && clicked.getBlockZ() == base.getBlockZ()
                    && (clicked.getBlockY() == base.getBlockY() || clicked.getBlockY() == base.getBlockY() + 1);
            if (!match) continue;
            event.setCancelled(true);
            // A failed start (e.g. player already has a run) must not consume the portal.
            boolean started = portalHandler.start(event.getPlayer(), portal.tier(), base.clone());
            if (started) {
                portals.remove(key(base));
                removePortal(portal);
            }
            return;
        }
    }

    public List<String> describeActivePortals() {
        long now = System.currentTimeMillis();
        return portals.values().stream()
                .filter(p -> p.expiresAtMillis() > now)
                .sorted(Comparator.comparing(p -> p.tier().toLowerCase(Locale.ROOT)))
                .map(p -> "&e" + p.tier() + " &7- &f" + p.base().getBlockX() + " "
                        + p.base().getBlockY() + " " + p.base().getBlockZ() + " &8(" 
                        + Math.max(1L, (p.expiresAtMillis() - now) / 60_000L) + " min)")
                .toList();
    }

    private String key(Location loc) {
        return loc.getWorld().getName() + ":" + loc.getBlockX() + ":" + loc.getBlockY() + ":" + loc.getBlockZ();
    }

    private String color(String value) {
        return ChatColor.translateAlternateColorCodes('&', value);
    }
}
