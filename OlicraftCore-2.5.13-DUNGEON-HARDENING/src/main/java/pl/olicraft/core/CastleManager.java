package pl.olicraft.core;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.*;
import org.bukkit.projectiles.Projectile;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.*;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

public final class CastleManager implements Listener {
    private final JavaPlugin plugin;
    private boolean building;
    private static final int BLOCKS_PER_TICK = 2500;

    public CastleManager(JavaPlugin plugin) { this.plugin = plugin; }

    public void build(CommandSender sender) {
        if (building) { sender.sendMessage(ChatColor.RED + "Model zamku jest już w trakcie wklejania."); return; }
        if (!plugin.getConfig().contains("spawn.world")) { sender.sendMessage(ChatColor.RED + "Najpierw ustaw spawn komendą /setspawn."); return; }
        World world = Bukkit.getWorld(plugin.getConfig().getString("spawn.world", "world"));
        if (world == null) { sender.sendMessage(ChatColor.RED + "Świat zapisany w /setspawn nie jest dostępny."); return; }
        try {
            Schematic schematic = loadSchematic();
            int ox = (int) Math.floor(plugin.getConfig().getDouble("spawn.x")) - schematic.width / 2;
            int oy = (int) Math.floor(plugin.getConfig().getDouble("spawn.y")) - 4;
            int oz = (int) Math.floor(plugin.getConfig().getDouble("spawn.z")) - schematic.length / 2;
            int minY = Math.max(world.getMinHeight(), oy);
            int maxY = Math.min(world.getMaxHeight() - 1, oy + schematic.height - 1);
            if (minY != oy || maxY != oy + schematic.height - 1) {
                sender.sendMessage(ChatColor.RED + "Za mało miejsca w pionie na model zamku. Zmień wysokość /setspawn."); return;
            }
            building = true;
            plugin.getConfig().set("castle.world", world.getName());
            plugin.getConfig().set("castle.min-x", ox); plugin.getConfig().set("castle.max-x", ox + schematic.width - 1);
            plugin.getConfig().set("castle.min-y", oy); plugin.getConfig().set("castle.max-y", oy + schematic.height - 1);
            plugin.getConfig().set("castle.min-z", oz); plugin.getConfig().set("castle.max-z", oz + schematic.length - 1);
            plugin.getConfig().set("castle.protected", false); plugin.saveConfig();
            sender.sendMessage(ChatColor.LIGHT_PURPLE + "Rozpoczynam wklejanie Królewskiej Cytadeli Olicraft...");
            final int[] index = {0};
            final int total = schematic.blocks.length;
            Bukkit.getScheduler().runTaskTimer(plugin, task -> {
                int end = Math.min(total, index[0] + BLOCKS_PER_TICK);
                for (; index[0] < end; index[0]++) {
                    int n = index[0];
                    int x = n % schematic.width;
                    int z = (n / schematic.width) % schematic.length;
                    int y = n / (schematic.width * schematic.length);
                    Block block = world.getBlockAt(ox + x, oy + y, oz + z);
                    block.setBlockData(schematic.blocks[n], false);
                }
                if (index[0] >= total) {
                    task.cancel(); building = false;
                    plugin.getConfig().set("castle.protected", true); plugin.saveConfig();
                    sender.sendMessage(ChatColor.GREEN + "Królewska Cytadela Olicraft została wklejona! Ochrona zamku jest aktywna.");
                }
            }, 1L, 1L);
        } catch (Exception ex) {
            building = false;
            plugin.getLogger().severe("Nie udało się wczytać castle.schem: " + ex.getMessage());
            sender.sendMessage(ChatColor.RED + "Nie udało się wczytać modelu zamku. Szczegóły są w konsoli.");
        }
    }

    private Schematic loadSchematic() throws IOException {
        InputStream resource = plugin.getResource("castle.schem");
        if (resource == null) throw new FileNotFoundException("Brak castle.schem w zasobach pluginu");
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new GZIPInputStream(resource)))) {
            int root = in.readUnsignedByte();
            if (root != 10) throw new IOException("Nieprawidłowy root NBT");
            readString(in);
            Map<String,Object> nbt = readCompound(in);
            int width = ((Number) nbt.get("Width")).intValue();
            int height = ((Number) nbt.get("Height")).intValue();
            int length = ((Number) nbt.get("Length")).intValue();
            @SuppressWarnings("unchecked") Map<String,Object> palette = (Map<String,Object>) nbt.get("Palette");
            byte[] data = (byte[]) nbt.get("BlockData");
            if (width < 1 || height < 1 || length < 1 || (long) width * height * length > 2_000_000L) throw new IOException("Nieprawidłowe wymiary schematu");
            Material[] materials = new Material[palette.size()];
            for (var entry : palette.entrySet()) {
                int id = ((Number) entry.getValue()).intValue();
                if (id < 0 || id >= materials.length) throw new IOException("Nieprawidłowa paleta schematu");
                String name = entry.getKey();
                Material material = Material.matchMaterial(name);
                if (material == null || !material.isBlock()) throw new IOException("Nieznany blok: " + name);
                materials[id] = material;
            }
            int volume = width * height * length;
            org.bukkit.block.data.BlockData[] blocks = new org.bukkit.block.data.BlockData[volume];
            int[] cursor = {0};
            for (int i=0;i<volume;i++) {
                int id = readVarInt(data, cursor);
                if (id < 0 || id >= materials.length || materials[id] == null) throw new IOException("Nieprawidłowy indeks bloku: " + id);
                blocks[i] = Bukkit.createBlockData(materials[id]);
            }
            return new Schematic(width,height,length,blocks);
        }
    }

    private static int readVarInt(byte[] bytes, int[] cursor) throws IOException {
        int result=0, shift=0;
        while (true) {
            if (cursor[0] >= bytes.length || shift > 28) throw new IOException("Uszkodzone BlockData");
            int b=bytes[cursor[0]++] & 0xff; result |= (b & 0x7f) << shift;
            if ((b & 0x80)==0) return result; shift += 7;
        }
    }
    private static String readString(DataInputStream in) throws IOException { int len=in.readUnsignedShort(); byte[] b=new byte[len]; in.readFully(b); return new String(b, java.nio.charset.StandardCharsets.UTF_8); }
    private static Map<String,Object> readCompound(DataInputStream in) throws IOException {
        Map<String,Object> map=new LinkedHashMap<>();
        while (true) { int type=in.readUnsignedByte(); if(type==0) return map; String name=readString(in); map.put(name,readPayload(in,type)); }
    }
    private static Object readPayload(DataInputStream in,int type) throws IOException {
        return switch(type) {
            case 1 -> in.readByte(); case 2 -> in.readShort(); case 3 -> in.readInt(); case 4 -> in.readLong();
            case 5 -> in.readFloat(); case 6 -> in.readDouble();
            case 7 -> { int n=in.readInt(); byte[] b=new byte[n]; in.readFully(b); yield b; }
            case 8 -> readString(in);
            case 9 -> { int child=in.readUnsignedByte(), n=in.readInt(); List<Object> list=new ArrayList<>(n); for(int i=0;i<n;i++) list.add(readPayload(in,child)); yield list; }
            case 10 -> readCompound(in);
            case 11 -> { int n=in.readInt(); int[] a=new int[n]; for(int i=0;i<n;i++)a[i]=in.readInt(); yield a; }
            case 12 -> { int n=in.readInt(); long[] a=new long[n]; for(int i=0;i<n;i++)a[i]=in.readLong(); yield a; }
            default -> throw new IOException("Nieznany typ NBT: "+type);
        };
    }
    private record Schematic(int width,int height,int length,org.bukkit.block.data.BlockData[] blocks) {}

    private boolean inside(Location loc) {
        if (loc == null || !plugin.getConfig().getBoolean("castle.protected", false)) return false;
        if (!Objects.equals(loc.getWorld().getName(), plugin.getConfig().getString("castle.world"))) return false;
        return loc.getBlockX() >= plugin.getConfig().getInt("castle.min-x") && loc.getBlockX() <= plugin.getConfig().getInt("castle.max-x")
                && loc.getBlockY() >= plugin.getConfig().getInt("castle.min-y") && loc.getBlockY() <= plugin.getConfig().getInt("castle.max-y")
                && loc.getBlockZ() >= plugin.getConfig().getInt("castle.min-z") && loc.getBlockZ() <= plugin.getConfig().getInt("castle.max-z");
    }
    @EventHandler public void onBreak(BlockBreakEvent e) { if (inside(e.getBlock().getLocation()) && !e.getPlayer().hasPermission("olicraft.admin")) e.setCancelled(true); }
    @EventHandler public void onPlace(BlockPlaceEvent e) { if (inside(e.getBlock().getLocation()) && !e.getPlayer().hasPermission("olicraft.admin")) e.setCancelled(true); }
    @EventHandler public void onPvp(EntityDamageByEntityEvent e) {
        Entity damager = e.getDamager();
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Entity shooter) damager = shooter;
        if (e.getEntity() instanceof Player victim && inside(victim.getLocation())) {
            if (damager instanceof Player || isHostile(damager)) e.setCancelled(true);
        }
        if (damager instanceof Player attacker && e.getEntity() instanceof Player && inside(attacker.getLocation())) e.setCancelled(true);
    }
    private boolean isHostile(Entity entity) {
        return entity instanceof Enemy;
    }
    @EventHandler public void onTarget(EntityTargetLivingEntityEvent e) { if (e.getTarget() instanceof Player p && inside(p.getLocation())) e.setCancelled(true); }
    @EventHandler public void onExplosionDamage(EntityDamageEvent e) { if (e.getEntity() instanceof Player p && inside(p.getLocation()) && (e.getCause() == EntityDamageEvent.DamageCause.BLOCK_EXPLOSION || e.getCause() == EntityDamageEvent.DamageCause.ENTITY_EXPLOSION)) e.setCancelled(true); }
    @EventHandler public void onSpawn(CreatureSpawnEvent e) { if (inside(e.getLocation()) && isHostile(e.getEntity())) e.setCancelled(true); }
    @EventHandler public void onEntityChangeBlock(EntityChangeBlockEvent e) { if (inside(e.getBlock().getLocation())) e.setCancelled(true); }
    @EventHandler public void onBurn(BlockBurnEvent e) { if (inside(e.getBlock().getLocation())) e.setCancelled(true); }
    @EventHandler public void onIgnite(BlockIgniteEvent e) { if (inside(e.getBlock().getLocation())) e.setCancelled(true); }
    @EventHandler public void onEntityExplode(EntityExplodeEvent e) {
        if (inside(e.getLocation())) e.setCancelled(true);
        else e.blockList().removeIf(b -> inside(b.getLocation()));
    }
    @EventHandler public void onBlockExplode(org.bukkit.event.block.BlockExplodeEvent e) {
        if (inside(e.getBlock().getLocation())) e.setCancelled(true);
        else e.blockList().removeIf(b -> inside(b.getLocation()));
    }
}
