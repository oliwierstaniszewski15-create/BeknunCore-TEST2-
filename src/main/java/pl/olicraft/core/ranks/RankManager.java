package pl.olicraft.core.ranks;

import org.bukkit.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.*;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.NamespacedKey;
import org.bukkit.plugin.java.JavaPlugin;
import java.io.File;
import java.sql.*;
import java.util.*;

/** Persistent timed ranks, signed vouchers and rank kits. */
public final class RankManager implements Listener, AutoCloseable {
    public enum Rank { GRACZ(0), VIP(1), SVIP(2), CRAFT(3); final int level; Rank(int l){level=l;} }
    private record State(Rank rank,long expiresAt,Rank previous,long previousExpiresAt) {}
    private final JavaPlugin plugin; private final Connection db; private final NamespacedKey voucherKey;
    private final Map<UUID,org.bukkit.permissions.PermissionAttachment> attachments=new HashMap<>();
    public RankManager(JavaPlugin plugin, File file) throws SQLException {
        this.plugin=plugin; db=DriverManager.getConnection("jdbc:sqlite:"+file.getAbsolutePath());
        try(Statement s=db.createStatement()){
            s.executeUpdate("CREATE TABLE IF NOT EXISTS player_ranks(uuid TEXT PRIMARY KEY,rank TEXT NOT NULL,expires_at INTEGER NOT NULL,previous_rank TEXT NOT NULL,previous_expires_at INTEGER NOT NULL DEFAULT 0)");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS kit_cooldowns(uuid TEXT NOT NULL,kit TEXT NOT NULL,claimed_at INTEGER NOT NULL,PRIMARY KEY(uuid,kit))");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS redeemed_vouchers(token TEXT PRIMARY KEY,redeemed_at INTEGER NOT NULL)");
        }
        try(Statement s=db.createStatement()){try{s.executeUpdate("ALTER TABLE player_ranks ADD COLUMN previous_expires_at INTEGER NOT NULL DEFAULT 0");}catch(SQLException ignored){}}
        voucherKey=new NamespacedKey(plugin,"rank_voucher");
        Bukkit.getScheduler().runTaskTimer(plugin,this::expireRanks,20L*30,20L*30);
        for(Player p:Bukkit.getOnlinePlayers()) refreshPermissions(p);
    }
    private synchronized State state(UUID id) throws SQLException {
        try(PreparedStatement p=db.prepareStatement("SELECT rank,expires_at,previous_rank,previous_expires_at FROM player_ranks WHERE uuid=?")){p.setString(1,id.toString());try(ResultSet r=p.executeQuery()){if(!r.next())return new State(Rank.GRACZ,0,Rank.GRACZ,0);return new State(Rank.valueOf(r.getString(1)),r.getLong(2),Rank.valueOf(r.getString(3)),r.getLong(4));}}
    }
    public Rank rank(UUID id){try{State s=state(id);if(s.expiresAt()>0&&s.expiresAt()<=System.currentTimeMillis())return s.previousExpiresAt()>0&&s.previousExpiresAt()<=System.currentTimeMillis()?Rank.GRACZ:s.previous();return s.rank();}catch(Exception e){plugin.getLogger().warning("Rank read failed: "+e.getMessage());return Rank.GRACZ;}}
    private synchronized void save(UUID id,Rank rank,long expiry,Rank previous,long previousExpiry)throws SQLException{
        try(PreparedStatement p=db.prepareStatement("INSERT OR REPLACE INTO player_ranks(uuid,rank,expires_at,previous_rank,previous_expires_at) VALUES(?,?,?,?,?)")){p.setString(1,id.toString());p.setString(2,rank.name());p.setLong(3,expiry);p.setString(4,previous.name());p.setLong(5,previousExpiry);p.executeUpdate();}
    }
    public synchronized void setRank(UUID id,Rank rank,int days)throws SQLException{
        if(days<1||days>3650)throw new IllegalArgumentException("Liczba dni musi wynosić 1–3650.");
        State old=state(id); Rank previous=old.expiresAt()>System.currentTimeMillis()?old.rank():old.previous();
        long previousExpiry=old.expiresAt()>System.currentTimeMillis()?old.expiresAt():old.previousExpiresAt();
        save(id,rank,System.currentTimeMillis()+days*86400000L,previous,previousExpiry);
        Player p=Bukkit.getPlayer(id);if(p!=null)refreshPermissions(p);
    }
    public synchronized void removeRank(UUID id)throws SQLException{try(PreparedStatement p=db.prepareStatement("DELETE FROM player_ranks WHERE uuid=?")){p.setString(1,id.toString());p.executeUpdate();}Player pl=Bukkit.getPlayer(id);if(pl!=null)refreshPermissions(pl);}
    private void expireRanks(){for(Player p:Bukkit.getOnlinePlayers())try{State s=state(p.getUniqueId());if(s.expiresAt()>0&&s.expiresAt()<=System.currentTimeMillis()){if(s.previous()==Rank.GRACZ||s.previousExpiresAt()>0&&s.previousExpiresAt()<=System.currentTimeMillis())removeRank(p.getUniqueId());else save(p.getUniqueId(),s.previous(),s.previousExpiresAt(),Rank.GRACZ,0);refreshPermissions(p);p.sendMessage(ChatColor.YELLOW+"Twoja ranga wygasła. Przywrócono poprzednią rangę.");}}catch(Exception e){plugin.getLogger().warning("Rank expiry failed: "+e.getMessage());}}
  public ItemStack voucher(Rank rank,int days){if(rank==Rank.GRACZ)throw new IllegalArgumentException("Brak vouchera GRACZ");if(days<1||days>3650)throw new IllegalArgumentException("Liczba dni musi wynosić 1–3650.");ItemStack item=new ItemStack(Material.ENCHANTED_BOOK);ItemMeta m=item.getItemMeta();m.setDisplayName(color(rank).toString()+ChatColor.BOLD.toString()+"Voucher "+rank);m.setLore(List.of(ChatColor.GRAY+"Czas trwania: "+days+" dni",ChatColor.YELLOW+"Kliknij PPM, aby aktywować."));m.getPersistentDataContainer().set(voucherKey,PersistentDataType.STRING,rank.name()+":"+days+":"+UUID.randomUUID());item.setItemMeta(m);return item;}
    @EventHandler public void voucherUse(PlayerInteractEvent e){if(e.getAction()!=org.bukkit.event.block.Action.RIGHT_CLICK_AIR&&e.getAction()!=org.bukkit.event.block.Action.RIGHT_CLICK_BLOCK)return;ItemStack it=e.getItem();if(it==null||!it.hasItemMeta())return;String token=it.getItemMeta().getPersistentDataContainer().get(voucherKey,PersistentDataType.STRING);if(token==null)return;e.setCancelled(true);String[] a=token.split(":");try{Rank r=Rank.valueOf(a[0]);int days=Integer.parseInt(a[1]);if(isVoucherRedeemed(a[2])){e.getPlayer().sendMessage(ChatColor.RED+"Ten voucher został już wykorzystany.");return;}Rank current=rank(e.getPlayer().getUniqueId());if(r.level<=current.level){e.getPlayer().sendMessage(ChatColor.RED+"Masz już taką lub wyższą rangę.");return;}setRank(e.getPlayer().getUniqueId(),r,days);markVoucherRedeemed(a[2]);if(it.getAmount()<=1){if(e.getHand()==org.bukkit.inventory.EquipmentSlot.OFF_HAND)e.getPlayer().getInventory().setItemInOffHand(null);else e.getPlayer().getInventory().setItemInMainHand(null);}else it.setAmount(it.getAmount()-1);e.getPlayer().sendMessage(ChatColor.GREEN+"Aktywowano rangę "+color(r)+r+ChatColor.GREEN+" na "+days+" dni!");}catch(Exception ex){e.getPlayer().sendMessage(ChatColor.RED+"Nie udało się aktywować vouchera.");}}
    private synchronized boolean isVoucherRedeemed(String token)throws SQLException{try(PreparedStatement p=db.prepareStatement("SELECT 1 FROM redeemed_vouchers WHERE token=?")){p.setString(1,token);try(ResultSet r=p.executeQuery()){return r.next();}}}
    private synchronized void markVoucherRedeemed(String token)throws SQLException{try(PreparedStatement p=db.prepareStatement("INSERT INTO redeemed_vouchers VALUES(?,?)")){p.setString(1,token);p.setLong(2,System.currentTimeMillis());p.executeUpdate();}}
    @EventHandler public void chatPrefix(AsyncPlayerChatEvent e){Rank r=rank(e.getPlayer().getUniqueId());if(r!=Rank.GRACZ)e.setFormat(color(r)+"["+r+"] "+ChatColor.RESET+e.getFormat());}
    @EventHandler public void join(PlayerJoinEvent e){refreshPermissions(e.getPlayer());}
    private void refreshPermissions(Player p){var old=attachments.remove(p.getUniqueId());if(old!=null)p.removeAttachment(old);var a=p.addAttachment(plugin);attachments.put(p.getUniqueId(),a);Rank r=rank(p.getUniqueId());a.setPermission("olicraft.rank.vip",r.level>=1);a.setPermission("olicraft.rank.svip",r.level>=2);a.setPermission("olicraft.rank.craft",r.level>=3);}
    public int extraHomes(UUID id){return switch(rank(id)){case VIP->3;case SVIP->6;case CRAFT->10;default->0;};}
    public int auctionLimit(UUID id){return switch(rank(id)){case VIP->2;case SVIP->5;case CRAFT->10;default->1;};}
    public boolean claimKit(Player p,String kit){Rank r=rank(p.getUniqueId());String k=kit.toUpperCase(Locale.ROOT);if(!k.equals("GRACZ")&&!k.equals(r.name())){p.sendMessage(ChatColor.RED+"Nie masz dostępu do tego kitu.");return true;}long cd=k.equals("GRACZ")?600_000L:86_400_000L;try{long last=0;try(PreparedStatement q=db.prepareStatement("SELECT claimed_at FROM kit_cooldowns WHERE uuid=? AND kit=?")){q.setString(1,p.getUniqueId().toString());q.setString(2,k);try(ResultSet rs=q.executeQuery()){if(rs.next())last=rs.getLong(1);}}long left=cd-(System.currentTimeMillis()-last);if(left>0){p.sendMessage(ChatColor.RED+"Kit dostępny za "+format(left)+".");return true;}ItemStack[] contents=kitItems(k);int needed=0;for(ItemStack x:contents)if(x!=null)needed+=(x.getAmount()+x.getMaxStackSize()-1)/x.getMaxStackSize();if(p.getInventory().firstEmpty()<0||emptySlots(p.getInventory())<needed){p.sendMessage(ChatColor.RED+"Ekwipunek pełny! Opróżnij miejsce.");return true;}for(ItemStack x:contents)p.getInventory().addItem(x);try(PreparedStatement q=db.prepareStatement("INSERT OR REPLACE INTO kit_cooldowns VALUES(?,?,?)")){q.setString(1,p.getUniqueId().toString());q.setString(2,k);q.setLong(3,System.currentTimeMillis());q.executeUpdate();}p.sendMessage(ChatColor.GREEN+"Odebrano KIT "+k+"!");}catch(Exception ex){plugin.getLogger().warning("Kit claim failed: "+ex.getMessage());p.sendMessage(ChatColor.RED+"Nie udało się odebrać kitu.");}return true;}
    private int emptySlots(PlayerInventory inv){int n=0;for(ItemStack i:inv.getStorageContents())if(i==null||i.getType().isAir())n++;return n;}
    private ItemStack[] kitItems(String k){List<ItemStack> out=new ArrayList<>();switch(k){case "GRACZ"->{for(Material m:List.of(Material.LEATHER_HELMET,Material.LEATHER_CHESTPLATE,Material.LEATHER_LEGGINGS,Material.LEATHER_BOOTS))out.add(named(new ItemStack(m),null));out.add(new ItemStack(Material.STONE_SWORD));out.add(new ItemStack(Material.STONE_PICKAXE));out.add(new ItemStack(Material.STONE_AXE));out.add(new ItemStack(Material.BREAD,16));out.add(new ItemStack(Material.TORCH,16));}
        case "VIP"->{for(Material m:List.of(Material.IRON_HELMET,Material.IRON_CHESTPLATE,Material.IRON_LEGGINGS,Material.IRON_BOOTS))out.add(named(new ItemStack(m),Rank.VIP));out.add(named(new ItemStack(Material.IRON_SWORD),Rank.VIP));out.add(named(new ItemStack(Material.IRON_PICKAXE),Rank.VIP));out.add(new ItemStack(Material.COOKED_CHICKEN,24));out.add(new ItemStack(Material.TORCH,16));out.add(new ItemStack(Material.GOLDEN_APPLE,8));}
        case "SVIP"->{for(Material m:List.of(Material.IRON_HELMET,Material.IRON_CHESTPLATE,Material.IRON_LEGGINGS,Material.IRON_BOOTS)){ItemStack x=new ItemStack(m);x.addUnsafeEnchantment(Enchantment.PROTECTION,3);x.addUnsafeEnchantment(Enchantment.UNBREAKING,3);out.add(named(x,Rank.SVIP));}ItemStack sw=new ItemStack(Material.IRON_SWORD);sw.addEnchantment(Enchantment.SHARPNESS,1);out.add(named(sw,Rank.SVIP));ItemStack pk=new ItemStack(Material.IRON_PICKAXE);pk.addEnchantment(Enchantment.EFFICIENCY,1);out.add(named(pk,Rank.SVIP));out.add(new ItemStack(Material.COOKED_CHICKEN,32));out.add(new ItemStack(Material.GOLDEN_APPLE,12));out.add(new ItemStack(Material.ENDER_PEARL,8));}
        case "CRAFT"->{for(Material m:List.of(Material.DIAMOND_HELMET,Material.DIAMOND_CHESTPLATE,Material.DIAMOND_LEGGINGS,Material.DIAMOND_BOOTS)){ItemStack x=new ItemStack(m);x.addEnchantment(Enchantment.PROTECTION,2);x.addEnchantment(Enchantment.UNBREAKING,3);x.addEnchantment(Enchantment.MENDING,1);out.add(named(x,Rank.CRAFT));}ItemStack sw=new ItemStack(Material.DIAMOND_SWORD);sw.addEnchantment(Enchantment.SHARPNESS,1);out.add(named(sw,Rank.CRAFT));ItemStack pk=new ItemStack(Material.DIAMOND_PICKAXE);pk.addEnchantment(Enchantment.EFFICIENCY,1);out.add(named(pk,Rank.CRAFT));out.add(new ItemStack(Material.COOKED_CHICKEN,32));out.add(new ItemStack(Material.GOLDEN_APPLE,16));out.add(new ItemStack(Material.ENDER_PEARL,12));}}
        if(!k.equals("GRACZ")){Rank rr=Rank.valueOf(k);for(int i=0;i<out.size();i++){ItemStack stack=out.get(i);if(stack!=null&&(!stack.hasItemMeta()||!stack.getItemMeta().hasDisplayName()))out.set(i,named(stack,rr));}}
        return out.toArray(ItemStack[]::new);}
  private ItemStack named(ItemStack i,Rank r){if(r==null)return i;ItemMeta m=i.getItemMeta();m.setDisplayName(color(r).toString()+ChatColor.BOLD.toString()+pretty(i.getType())+" "+r);i.setItemMeta(m);return i;}
    private String pretty(Material m){String s=m.name().toLowerCase(Locale.ROOT).replace('_',' ');StringBuilder b=new StringBuilder();for(String w:s.split(" "))b.append(Character.toUpperCase(w.charAt(0))).append(w.substring(1)).append(' ');return b.toString().trim();}
    public static ChatColor color(Rank r){return switch(r){case VIP->ChatColor.YELLOW;case SVIP->ChatColor.GOLD;case CRAFT->ChatColor.LIGHT_PURPLE;default->ChatColor.GRAY;};}
    private String format(long ms){long s=ms/1000;return (s/3600)+"h "+((s%3600)/60)+"m";}
    public boolean adminCommand(org.bukkit.command.CommandSender sender,String[] a){if(!sender.hasPermission("olicraft.admin")){sender.sendMessage(ChatColor.RED+"Brak uprawnień.");return true;}if(a.length<2){sender.sendMessage("/rank <set|remove|check|givevoucher> ...");return true;}try{String sub=a[0].toLowerCase(Locale.ROOT);OfflinePlayer target=Bukkit.getOfflinePlayer(a[1]);switch(sub){case "set"->{if(a.length!=4)throw new IllegalArgumentException("/rank set <gracz> <VIP|SVIP|CRAFT> <dni>");Rank r=Rank.valueOf(a[2].toUpperCase(Locale.ROOT));if(r==Rank.GRACZ)throw new IllegalArgumentException("Nie można ustawić GRACZ jako rangę czasową.");setRank(target.getUniqueId(),r,Integer.parseInt(a[3]));sender.sendMessage(ChatColor.GREEN+"Ustawiono "+r+" dla "+target.getName()+".");}case "remove"->{removeRank(target.getUniqueId());sender.sendMessage(ChatColor.GREEN+"Usunięto rangę gracza.");}case "check"->{State s=state(target.getUniqueId());sender.sendMessage("Ranga: "+rank(target.getUniqueId())+(s.expiresAt()>0?" | pozostało: "+format(Math.max(0,s.expiresAt()-System.currentTimeMillis())):" | bezterminowa"));}case "givevoucher"->{if(a.length!=4)throw new IllegalArgumentException("/rank givevoucher <gracz> <VIP|SVIP|CRAFT> <dni>");Rank r=Rank.valueOf(a[2].toUpperCase(Locale.ROOT));int days=Integer.parseInt(a[3]);Player p=target.getPlayer();if(p==null)throw new IllegalArgumentException("Gracz musi być online.");p.getInventory().addItem(voucher(r,days));sender.sendMessage(ChatColor.GREEN+"Wydano voucher.");}default->sender.sendMessage("/rank <set|remove|check|givevoucher> ...");}}catch(Exception ex){sender.sendMessage(ChatColor.RED+ex.getMessage());}return true;}
    @Override public void close(){try{db.close();}catch(SQLException ignored){}for(var e:attachments.entrySet()){Player p=Bukkit.getPlayer(e.getKey());if(p!=null)p.removeAttachment(e.getValue());}}
}
