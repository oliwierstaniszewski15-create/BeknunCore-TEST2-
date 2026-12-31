package pl.olicraft.core;

import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import pl.olicraft.core.economy.ChequeListener;
import pl.olicraft.core.economy.EconomyStore;
import pl.olicraft.core.ranks.RankManager;
import pl.olicraft.core.weapons.SpecialWeaponManager;

import java.sql.SQLException;
import java.util.*;

/** Physical Olicraft crates with PDC-protected keys and configurable one-roll loot pools. */
public final class ChestManager implements Listener {
    public enum Tier {
        POSPOLITA("pospolita", "Pospolita", ChatColor.WHITE, Material.CHEST),
        NIEPOSPOLITA("niepospolita", "Niepospolita", ChatColor.GREEN, Material.TRAPPED_CHEST),
        RZADKA("rzadka", "Rzadka", ChatColor.AQUA, Material.BARREL),
        EPICKA("epicka", "Epicka", ChatColor.LIGHT_PURPLE, Material.COPPER_CHEST),
        CRAFT("craft", "CRAFT", ChatColor.GOLD, Material.ENDER_CHEST);
        final String id, display; final ChatColor color; final Material icon;
        Tier(String id, String display, ChatColor color, Material icon) { this.id=id; this.display=display; this.color=color; this.icon=icon; }
        static Tier parse(String value) { for (Tier t:values()) if(t.id.equalsIgnoreCase(value)||t.name().equalsIgnoreCase(value)) return t; return null; }
    }

    private static final UUID CHEST_BANK = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private final JavaPlugin plugin;
    private final EconomyStore economy;
    private final ChequeListener cheques;
    private final RankManager ranks;
    private final SpecialWeaponManager weapons;
    private final NamespacedKey keyType;
    private final Set<String> opening = new HashSet<>();
    private final Random random = new Random();

    public ChestManager(JavaPlugin plugin, EconomyStore economy, ChequeListener cheques, RankManager ranks, SpecialWeaponManager weapons) {
        this.plugin=plugin; this.economy=economy; this.cheques=cheques; this.ranks=ranks; this.weapons=weapons;
        this.keyType=new NamespacedKey(plugin,"olicraft_chest_key");
        if (!plugin.getConfig().isList("chests.registered")) plugin.getConfig().set("chests.registered", new ArrayList<String>());
        plugin.saveConfig();
    }

    public ItemStack createKey(Tier tier, int amount) {
        ItemStack item=new ItemStack(Material.TRIPWIRE_HOOK, Math.max(1,Math.min(64,amount)));
        ItemMeta meta=item.getItemMeta();
  meta.setDisplayName(tier.color.toString() + ChatColor.GREEN.toString() + ChatColor.BOLD.toString() + "Skrzynia");
        meta.setLore(List.of(ChatColor.GRAY+"Otwiera skrzynkę "+tier.display+".",ChatColor.DARK_GRAY+"Unikalny klucz Olicraft"));
        meta.getPersistentDataContainer().set(keyType,PersistentDataType.STRING,tier.id);
        item.setItemMeta(meta);
        return item;
    }

    public boolean rollDungeonKey(org.bukkit.inventory.Inventory inventory, String dungeonTier, boolean bossChest) {
        String tier=dungeonTier.toUpperCase(Locale.ROOT);
        double roomChance=plugin.getConfig().getDouble("dungeons.chest-keys.chances."+tier+".room", defaultKeyChance(tier,false));
        double bossChance=plugin.getConfig().getDouble("dungeons.chest-keys.chances."+tier+".boss", defaultKeyChance(tier,true));
        double chance=bossChest?bossChance:roomChance;
        if(chance<=0 || random.nextDouble()>=chance) return false;
        List<Tier> eligible=switch(tier) {
            case "F" -> List.of(Tier.POSPOLITA);
            case "E" -> List.of(Tier.POSPOLITA,Tier.NIEPOSPOLITA);
            case "B" -> List.of(Tier.NIEPOSPOLITA,Tier.RZADKA);
            case "A" -> List.of(Tier.RZADKA,Tier.EPICKA);
            case "S" -> List.of(Tier.EPICKA,Tier.CRAFT);
            case "S+" -> List.of(Tier.EPICKA,Tier.CRAFT);
            default -> List.of();
        };
        if(eligible.isEmpty()) return false;
        Tier selected=eligible.get(random.nextInt(eligible.size()));
        Map<Integer,ItemStack> overflow=inventory.addItem(createKey(selected,1));
        if(!overflow.isEmpty()) {
            plugin.getLogger().warning("Brak miejsca na klucz "+selected+" w skrzyni lochu "+tier+".");
            return false;
        }
        return true;
    }

    private double defaultKeyChance(String tier, boolean boss) {
        double room=switch(tier){case "F"->.15;case "E"->.20;case "B"->.25;case "A"->.30;case "S"->.35;case "S+"->.40;default->0;};
        double bossChance=switch(tier){case "F"->.30;case "E"->.40;case "B"->.50;case "A"->.60;case "S"->.70;case "S+"->.80;default->0;};
        return boss?bossChance:room;
    }

    public boolean adminCommand(org.bukkit.command.CommandSender sender, String[] args) {
        if(!sender.hasPermission("olicraft.admin")){sender.sendMessage(ChatColor.RED+"Brak uprawnień.");return true;}
        if(args.length==0){sender.sendMessage(ChatColor.YELLOW+"/chest set <pospolita|niepospolita|rzadka|epicka|craft> | /chest givekey <gracz> <typ> [ilość]");return true;}
        if(args[0].equalsIgnoreCase("set")) {
            if(!(sender instanceof Player p)){sender.sendMessage(ChatColor.RED+"Ta komenda jest tylko dla gracza.");return true;}
            if(args.length!=2){p.sendMessage(ChatColor.YELLOW+"Użycie: /chest set <typ>");return true;}
            Tier tier=Tier.parse(args[1]); if(tier==null){p.sendMessage(ChatColor.RED+"Nieznany typ skrzynki.");return true;}
            Block block=p.getTargetBlockExact(6);
            if(block==null||block.getType()!=tier.icon){p.sendMessage(ChatColor.RED+"Dla tej skrzynki wyceluj w blok: "+tier.icon.name()+".");return true;}
            String loc=locationKey(block.getLocation());
            List<String> registered=new ArrayList<>(plugin.getConfig().getStringList("chests.registered"));
            registered.removeIf(s->s.startsWith(loc+"|")); registered.add(loc+"|"+tier.id);
            plugin.getConfig().set("chests.registered",registered);plugin.saveConfig();
            p.sendMessage(ChatColor.GREEN+"Ustawiono skrzynkę "+tier.color+tier.display+ChatColor.GREEN+". Otwieranie PPM wymaga pasującego klucza.");return true;
        }
        if(args[0].equalsIgnoreCase("givekey")) {
            if(args.length<3||args.length>4){sender.sendMessage(ChatColor.YELLOW+"Użycie: /chest givekey <gracz> <typ> [ilość]");return true;}
            Player target=Bukkit.getPlayerExact(args[1]); if(target==null){sender.sendMessage(ChatColor.RED+"Gracz musi być online.");return true;}
            Tier tier=Tier.parse(args[2]); if(tier==null){sender.sendMessage(ChatColor.RED+"Nieznany typ klucza.");return true;}
            int amount=1;try{if(args.length==4)amount=Integer.parseInt(args[3]);}catch(NumberFormatException ex){sender.sendMessage(ChatColor.RED+"Ilość musi być liczbą.");return true;}
            if(amount<1||amount>2304){sender.sendMessage(ChatColor.RED+"Ilość musi wynosić 1–2304.");return true;}
            int left=amount;while(left>0){int batch=Math.min(64,left);Map<Integer,ItemStack> overflow=target.getInventory().addItem(createKey(tier,batch));overflow.values().forEach(it->target.getWorld().dropItemNaturally(target.getLocation(),it));left-=batch;}
            sender.sendMessage(ChatColor.GREEN+"Wydano "+amount+" kluczy "+tier.display+" dla "+target.getName()+".");return true;
        }
        sender.sendMessage(ChatColor.YELLOW+"/chest set <typ> | /chest givekey <gracz> <typ> [ilość]");return true;
    }

    @EventHandler(ignoreCancelled=true)
    public void onCrateUse(PlayerInteractEvent event) {
        if(event.getAction()!=Action.RIGHT_CLICK_BLOCK||event.getClickedBlock()==null||event.getHand()!=org.bukkit.inventory.EquipmentSlot.HAND)return;
        String loc=locationKey(event.getClickedBlock().getLocation());
        Tier tier=registeredTier(loc); if(tier==null)return;
        event.setCancelled(true);
        Player player=event.getPlayer();
        if(opening.contains(loc)) {player.sendMessage(ChatColor.RED+"Ta skrzynka jest właśnie otwierana.");return;}
        if(!hasEmptyStorageSlot(player)) {player.sendMessage(ChatColor.RED+"Ekwipunek pełny! Zrób miejsce przed otwarciem skrzynki.");return;}
        if(!consumeKey(player,tier)) {player.sendMessage(ChatColor.RED+"Nie masz klucza do tej skrzynki: "+tier.display+".");return;}
        String path="chests.loot."+tier.id;
        List<String> pool=plugin.getConfig().getStringList(path);
        if(pool.isEmpty()) {giveKeyBack(player,tier);player.sendMessage(ChatColor.RED+"Ta skrzynka nie ma skonfigurowanego łupu. Klucz zwrócono.");return;}
        String reward=pool.get(random.nextInt(pool.size()));
        ItemStack item;
        try { item=createReward(reward); }
        catch(Exception ex){giveKeyBack(player,tier);plugin.getLogger().warning("Nieprawidłowa nagroda "+reward+" w "+path+": "+ex.getMessage());player.sendMessage(ChatColor.RED+"Nie udało się wylosować nagrody. Klucz zwrócono.");return;}
        Map<Integer,ItemStack> fits=player.getInventory().addItem(item);
        if(!fits.isEmpty()) {fits.values().forEach(it->player.getWorld().dropItemNaturally(player.getLocation(),it));}
        opening.add(loc);
        player.playSound(player.getLocation(),Sound.BLOCK_CHEST_OPEN,0.8f,0.8f);
        player.sendTitle(tier.color+"✦ "+tier.display+" ✦",ChatColor.GRAY+"Losowanie nagrody...",0,20,5);
        Bukkit.getScheduler().runTaskLater(plugin,()->{
            player.playSound(player.getLocation(),Sound.ENTITY_PLAYER_LEVELUP,0.8f,1.2f);
            player.sendTitle(ChatColor.GOLD+"Wylosowano!",ChatColor.YELLOW+rewardLabel(reward),0,35,10);
            opening.remove(loc);
        },20L);
    }

    private ItemStack createReward(String spec) throws SQLException {
        String[] p=spec.split(":");
        switch(p[0].toUpperCase(Locale.ROOT)) {
            case "ITEM" -> {if(p.length!=3)throw new IllegalArgumentException("ITEM:MATERIAL:ilość");Material m=Material.matchMaterial(p[1]);int amount=Integer.parseInt(p[2]);if(m==null||!m.isItem()||amount<1||amount>m.getMaxStackSize())throw new IllegalArgumentException("Nieprawidłowy przedmiot");return new ItemStack(m,amount);}
            case "VOUCHER" -> {if(p.length!=3)throw new IllegalArgumentException("VOUCHER:RANGA:dni");return ranks.voucher(RankManager.Rank.valueOf(p[1].toUpperCase(Locale.ROOT)),Integer.parseInt(p[2]));}
            case "WEAPON" -> {if(p.length!=1)throw new IllegalArgumentException("WEAPON");return weapons.randomWeapon();}
            case "KEY" -> {if(p.length!=3)throw new IllegalArgumentException("KEY:typ:ilość");Tier t=Tier.parse(p[1]);if(t==null)throw new IllegalArgumentException("Nieznany klucz");int n=Integer.parseInt(p[2]);if(n<1||n>64)throw new IllegalArgumentException("Nieprawidłowa ilość kluczy");return createKey(t,n);}
            case "MONEY" -> {if(p.length!=2)throw new IllegalArgumentException("MONEY:kwota");double amount=Double.parseDouble(p[1]);if(!Double.isFinite(amount)||amount<=0)throw new IllegalArgumentException("Nieprawidłowa kwota");if(!economy.deposit(CHEST_BANK,"Olicraft Chest Rewards",amount))throw new IllegalStateException("Nie udało się zabezpieczyć środków czeku");String id=economy.createCheque(CHEST_BANK,"Olicraft Chest Rewards",amount);if(id==null)throw new IllegalStateException("Nie udało się utworzyć czeku");return cheques.create(id,amount);}
            default -> throw new IllegalArgumentException("Nieznany typ nagrody");
        }
    }
    private String rewardLabel(String spec){return spec.replace(':',' ');}
    private boolean hasEmptyStorageSlot(Player p){for(int i=0;i<36;i++){ItemStack it=p.getInventory().getItem(i);if(it==null||it.getType().isAir())return true;}return false;}
    private boolean consumeKey(Player p,Tier tier){for(int i=0;i<36;i++){ItemStack it=p.getInventory().getItem(i);if(isKey(it,tier)){if(it.getAmount()<=1)p.getInventory().setItem(i,null);else it.setAmount(it.getAmount()-1);return true;}}ItemStack off=p.getInventory().getItemInOffHand();if(isKey(off,tier)){if(off.getAmount()<=1)p.getInventory().setItemInOffHand(null);else off.setAmount(off.getAmount()-1);return true;}return false;}
    private boolean isKey(ItemStack item,Tier tier){return item!=null&&item.hasItemMeta()&&tier.id.equals(item.getItemMeta().getPersistentDataContainer().get(keyType,PersistentDataType.STRING));}
    private void giveKeyBack(Player p,Tier tier){Map<Integer,ItemStack> over=p.getInventory().addItem(createKey(tier,1));over.values().forEach(it->p.getWorld().dropItemNaturally(p.getLocation(),it));}
    private Tier registeredTier(String loc){for(String entry:plugin.getConfig().getStringList("chests.registered")){String[] p=entry.split("\\|",2);if(p.length==2&&p[0].equals(loc))return Tier.parse(p[1]);}return null;}
    private String locationKey(Location l){return l.getWorld().getName()+":"+l.getBlockX()+":"+l.getBlockY()+":"+l.getBlockZ();}
}
