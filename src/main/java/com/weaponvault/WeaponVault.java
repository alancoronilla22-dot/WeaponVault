package com.weaponvault;

import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Level;

public final class WeaponVault extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {
    private static final String ADMIN="weaponvault.admin";
    private static final int PAGE_SIZE=45;
    private static final Material TOKEN_MATERIAL=Material.ECHO_SHARD;
    private NamespacedKey tokenKey,serialKey,ownerKey,weaponKey,previewKey;
    private YamlConfiguration data;
    private Path dataFile;
    private MythicBridge bridge;
    private boolean bridgeWarned;
    private final Set<UUID> committing=new HashSet<>();
    private enum Screen { LIST, CONFIRM }
    private static final class Panel implements InventoryHolder {
        final UUID viewer; final Screen screen; final int page; final String choice;
        final Map<Integer,String> slots=new HashMap<>();
        Inventory inv;
        Panel(Player p,Screen screen,int page,String choice) {viewer=p.getUniqueId();this.screen=screen;this.page=page;this.choice=choice;}
        @Override public Inventory getInventory(){return inv;}
    }
    @Override public void onEnable() {
        saveDefaultConfig();
        dataFile=getDataFolder().toPath().resolve("data.yml");
        data=new YamlConfiguration();
        try{
            Files.createDirectories(dataFile.getParent());
            if(Files.exists(dataFile)) data.load(dataFile.toFile());
        }catch(Exception e){
            getLogger().log(Level.SEVERE,"Could not read data.yml; refusing to overwrite it.",e);
            Bukkit.getPluginManager().disablePlugin(this);return;
        }
        tokenKey=new NamespacedKey(this,"claim_token");
        serialKey=new NamespacedKey(this,"claim_serial");
        ownerKey=new NamespacedKey(this,"claim_owner");
        weaponKey=new NamespacedKey(this,"claimed_weapon");
        previewKey=new NamespacedKey(this,"menu_preview");
        for(String n:List.of("weapons","wp")){
            PluginCommand c=Objects.requireNonNull(getCommand(n));c.setExecutor(this);c.setTabCompleter(this);
        }
        Bukkit.getPluginManager().registerEvents(this,this);
        connect();
        getLogger().info("WeaponVault ready: "+catalog().size()+" visible weapons. Install MythicMobs and /wp add to register items.");
    }
    private boolean save() {
        Path temp=null;
        try{
            temp=Files.createTempFile(dataFile.getParent(),"vault-",".tmp");
            data.save(temp.toFile());
            try{Files.move(temp,dataFile,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);}
            catch(AtomicMoveNotSupportedException e){Files.move(temp,dataFile,StandardCopyOption.REPLACE_EXISTING);}
            return true;
        }catch(IOException e){
            getLogger().log(Level.SEVERE,"Could not save weapon vault.",e);return false;
        }finally{if(temp!=null)try{Files.deleteIfExists(temp);}catch(IOException ignored){}}
    }
    private void warnBridge(Exception ex){
        if(!bridgeWarned){getLogger().log(Level.WARNING,"MythicMobs item API unavailable; claims are blocked until it works.",ex);bridgeWarned=true;}
    }
    private boolean connect(){
        Plugin mm=Bukkit.getPluginManager().getPlugin("MythicMobs");
        if(mm==null||!mm.isEnabled()){bridge=null;return false;}
        try{bridge=new MythicBridge(mm);bridgeWarned=false;return true;}
        catch(ReflectiveOperationException|RuntimeException e){bridge=null;warnBridge(e);return false;}
    }
    private String identify(ItemStack i){
        if(bridge==null||!bridge.active()||i==null||!i.hasItemMeta())return null;
        try{return bridge.identify(i);}catch(ReflectiveOperationException|RuntimeException e){warnBridge(e);return null;}
    }
    private ItemStack generate(String id){
        if(bridge==null||!bridge.active())return null;
        try{return bridge.generate(id);}catch(ReflectiveOperationException|RuntimeException e){warnBridge(e);return null;}
    }
    private List<String> names(){
        if(bridge==null||!bridge.active())return List.of();
        try{return bridge.names();}catch(ReflectiveOperationException|RuntimeException e){warnBridge(e);return List.of();}
    }
    private List<String> catalog(){return new ArrayList<>(new LinkedHashSet<>(data.getStringList("catalog")));}
    private Set<String> registered(){return new LinkedHashSet<>(data.getStringList("registered"));}
    private String playerPath(UUID id){return "players."+id+".claimed";}
    private List<String> claims(UUID id){return new ArrayList<>(new LinkedHashSet<>(data.getStringList(playerPath(id))));}
    private List<String> claims(Player p){return claims(p.getUniqueId());}
    private String read(ItemStack i,NamespacedKey key){
        if(i==null||i.getType().isAir()||!i.hasItemMeta())return null;
        return i.getItemMeta().getPersistentDataContainer().get(key,PersistentDataType.STRING);
    }
    private boolean tagged(ItemStack i){return read(i,serialKey)!=null||read(i,ownerKey)!=null||read(i,weaponKey)!=null;}
    private boolean preview(ItemStack i){return read(i,previewKey)!=null;}
    private boolean unboundRegistered(ItemStack i){
        if(!getConfig().getBoolean("protect-registered-weapons",true))return false;
        if(i==null||!i.hasItemMeta())return false;
        String id=identify(i);
        return id!=null&&registered().contains(id);
    }
    private boolean serial(String id){return id!=null&&id.matches("[0-9a-f-]{36}");}
    private boolean owned(Player p,ItemStack i){
        if(i==null||i.getAmount()!=1||preview(i))return false;
        String s=read(i,serialKey),id=read(i,weaponKey),owner=read(i,ownerKey);
        if(!serial(s)||id==null||!p.getUniqueId().toString().equals(owner))return false;
        return owner.equals(data.getString("issued."+s+".owner"))&&id.equals(data.getString("issued."+s+".weapon"))&&claims(p).contains(id);
    }
    private boolean denied(Player p,ItemStack i){
        if(preview(i))return true;
        if(tagged(i))return !owned(p,i);
        return !p.hasPermission(ADMIN)&&unboundRegistered(i);
    }
    private boolean transferRestricted(Player p,ItemStack i){
        return preview(i)||tagged(i)||(!p.hasPermission(ADMIN)&&unboundRegistered(i));
    }
    private boolean anyRestricted(ItemStack i){return preview(i)||tagged(i)||unboundRegistered(i);}
    private boolean hasSerial(Player p,String id){
        if(id==null)return false;
        for(ItemStack i:p.getInventory().getContents())if(id.equals(read(i,serialKey)))return true;
        return id.equals(read(p.getItemOnCursor(),serialKey));
    }
    private boolean validToken(ItemStack i){
        String id=read(i,tokenKey);
        return i!=null&&i.getType()==TOKEN_MATERIAL&&serial(id)&&data.getBoolean("tokens."+id,false);
    }
    private int tokenSlot(Player p){
        ItemStack[] inv=p.getInventory().getStorageContents();
        for(int i=0;i<inv.length;i++)if(validToken(inv[i]))return i;
        return -1;
    }
    private int tokenCount(Player p){
        Set<String> ids=new HashSet<>();
        for(ItemStack i:p.getInventory().getStorageContents())if(validToken(i))ids.add(read(i,tokenKey));
        return ids.size();
    }
    private void consume(Player p,int slot){
        if(slot<0)return;ItemStack i=p.getInventory().getItem(slot);
        if(i==null)return;
        if(i.getAmount()<=1)p.getInventory().setItem(slot,null);
        else{i.setAmount(i.getAmount()-1);p.getInventory().setItem(slot,i);}
    }
    private ItemStack icon(Material material,String title,List<String> lines){
        ItemStack i=new ItemStack(material);ItemMeta m=i.getItemMeta();
        m.setDisplayName(title);m.setLore(lines);i.setItemMeta(m);return i;
    }
    private ItemStack token(String id){
        ItemStack i=icon(TOKEN_MATERIAL,ChatColor.LIGHT_PURPLE+"Weapon Claim Token",
            List.of(ChatColor.GRAY+"One additional unique weapon",ChatColor.YELLOW+"Open /weapons and confirm a new weapon.",ChatColor.GRAY+"Admin-issued • single use"));
        ItemMeta m=i.getItemMeta();m.getPersistentDataContainer().set(tokenKey,PersistentDataType.STRING,id);i.setItemMeta(m);return i;
    }
    private ItemStack issued(ItemStack actual,Player p,String id,String serial){
        ItemStack i=actual.clone();i.setAmount(1);ItemMeta m=i.getItemMeta();PersistentDataContainer d=m.getPersistentDataContainer();
        d.set(serialKey,PersistentDataType.STRING,serial);
        d.set(ownerKey,PersistentDataType.STRING,p.getUniqueId().toString());
        d.set(weaponKey,PersistentDataType.STRING,id);
        i.setItemMeta(m);
        // If modifying metadata makes MythicMobs stop identifying the item, fail closed.
        return id.equals(identify(i))?i:null;
    }
    private ItemStack display(Player p,String id) {
        ItemStack actual=generate(id);
        if(actual==null)return icon(Material.BARRIER,ChatColor.RED+id,List.of("Weapon unavailable. Tell an admin."));
        ItemStack i=actual.clone();ItemMeta m=i.getItemMeta();
        List<String> lore=m.hasLore()?new ArrayList<>(Objects.requireNonNull(m.getLore())):new ArrayList<>();
        lore.add("");lore.add(ChatColor.DARK_GRAY+"Weapon Vault");
        ClaimRules.Decision decision=ClaimRules.choose(claims(p),id,tokenSlot(p)>=0);
        lore.add(switch(decision){
            case FREE->ChatColor.GREEN+"Free first weapon";
            case TOKEN->ChatColor.GREEN+"Claim with one token";
            case NEED_TOKEN->ChatColor.RED+"Locked — requires Weapon Claim Token";
            case ALREADY_CLAIMED->ChatColor.AQUA+"Already claimed";
        });
        m.setLore(lore);m.getPersistentDataContainer().set(previewKey,PersistentDataType.STRING,"1");
        i.setItemMeta(m);return i;
    }
    private Panel panel(Player p,Screen s,int page,String choice,int size,String title){
        Panel h=new Panel(p,s,page,choice);h.inv=Bukkit.createInventory(h,size,title);return h;
    }
    private boolean active(Player p){return p.isOnline()&&!p.isDead()&&p.getGameMode()!=GameMode.SPECTATOR;}
    private void open(Player p,int page){
        if(!active(p))return;
        if(!connect()){p.sendMessage(ChatColor.RED+"Weapon provider unavailable. Ask an admin to install/check MythicMobs.");return;}
        List<String> items=catalog();
        int last=Math.max(0,(items.size()-1)/PAGE_SIZE);page=Math.max(0,Math.min(page,last));
        Panel h=panel(p,Screen.LIST,page,null,54,"Weapon Vault • "+(page+1)+"/"+(last+1));
        int start=page*PAGE_SIZE;
        for(int i=0;i<PAGE_SIZE&&start+i<items.size();i++){
            String id=items.get(start+i);h.slots.put(i,id);h.inv.setItem(i,display(p,id));
        }
        if(items.isEmpty())h.inv.setItem(22,icon(Material.BARRIER,ChatColor.YELLOW+"No weapons configured",List.of("Ask an admin to add installed weapons.")));
        if(page>0)h.inv.setItem(45,icon(Material.ARROW,ChatColor.YELLOW+"Previous page",List.of()));
        if(page<last)h.inv.setItem(53,icon(Material.ARROW,ChatColor.YELLOW+"Next page",List.of()));
        h.inv.setItem(49,icon(Material.BOOK,ChatColor.GOLD+"Your weapon claims",
            List.of(ChatColor.GRAY+"Claimed: "+claims(p).size(),ChatColor.GRAY+"Valid tokens: "+tokenCount(p),
            ChatColor.GREEN+(claims(p).isEmpty()?"First weapon is free.":"Each additional weapon requires a token."))));
        p.openInventory(h.inv);
    }
    private void confirm(Player p,int page,String id){
        if(!catalog().contains(id)){p.sendMessage("Weapon no longer available.");return;}
        ClaimRules.Decision d=ClaimRules.choose(claims(p),id,tokenSlot(p)>=0);
        if(d==ClaimRules.Decision.NEED_TOKEN){p.sendMessage(ChatColor.RED+"You need a Weapon Claim Token for another weapon.");return;}
        if(d==ClaimRules.Decision.ALREADY_CLAIMED){p.sendMessage(ChatColor.YELLOW+"You already claimed this weapon. No token used.");return;}
        if(generate(id)==null){p.sendMessage(ChatColor.RED+"Weapon unavailable. No token used.");return;}
        Panel h=panel(p,Screen.CONFIRM,page,id,27,"Confirm weapon claim");
        h.inv.setItem(13,display(p,id));
        h.inv.setItem(11,icon(Material.LIME_WOOL,ChatColor.GREEN+"Confirm claim",
            List.of(d==ClaimRules.Decision.FREE?"First weapon: free.":"Consumes one Weapon Claim Token.","You keep all previous weapons.")));
        h.inv.setItem(15,icon(Material.RED_WOOL,ChatColor.RED+"Cancel",List.of("No token used.")));p.openInventory(h.inv);
    }
    private void claim(Player p,String id){
        if(!active(p)||!committing.add(p.getUniqueId()))return;
        try {
            if(!catalog().contains(id)||!connect()){p.sendMessage(ChatColor.RED+"Weapon provider unavailable. No token used.");return;}
            List<String> before=claims(p);
            int tokenSlot=tokenSlot(p);
            ClaimRules.Decision decision=ClaimRules.choose(before,id,tokenSlot>=0);
            if(decision==ClaimRules.Decision.NEED_TOKEN||decision==ClaimRules.Decision.ALREADY_CLAIMED){
                p.sendMessage(ChatColor.RED+(decision==ClaimRules.Decision.NEED_TOKEN?"A valid claim token is required.":"Already claimed."));return;
            }
            int empty=p.getInventory().firstEmpty();
            if(empty<0){p.sendMessage(ChatColor.RED+"Free one inventory slot first. No token used.");return;}
            ItemStack source=generate(id);
            if(source==null){p.sendMessage(ChatColor.RED+"Could not generate the actual weapon. No token used.");return;}
            String serial=UUID.randomUUID().toString();ItemStack result=issued(source,p,id,serial);
            if(result==null){p.sendMessage(ChatColor.RED+"Item metadata could not be verified. No token used.");return;}
            boolean extra=decision==ClaimRules.Decision.TOKEN;
            String tokenId=extra?read(p.getInventory().getItem(tokenSlot),tokenKey):null;
            if(extra&&(!serial(tokenId)||!validToken(p.getInventory().getItem(tokenSlot))))return;
            List<String> after=new ArrayList<>(before);after.add(id);
            String issuePath="issued."+serial;
            data.set(playerPath(p.getUniqueId()),after);
            data.set(issuePath+".owner",p.getUniqueId().toString());
            data.set(issuePath+".weapon",id);
            if(extra)data.set("tokens."+tokenId,null);
            if(!save()){
                data.set(playerPath(p.getUniqueId()),before);data.set(issuePath,null);
                if(extra)data.set("tokens."+tokenId,true);
                p.sendMessage(ChatColor.RED+"Could not save claim. No token used.");return;
            }
            if(extra)consume(p,tokenSlot);
            p.getInventory().setItem(empty,result);
            p.sendMessage(ChatColor.GREEN+"Weapon claimed! "+ChatColor.GRAY+"Total unlocked: "+after.size());
            p.playSound(p.getLocation(),Sound.ENTITY_PLAYER_LEVELUP,.8f,1.3f);
        }finally{committing.remove(p.getUniqueId());}
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void click(InventoryClickEvent e){
        if(e.getView().getTopInventory().getHolder() instanceof Panel h){
            e.setCancelled(true);
            if(!(e.getWhoClicked() instanceof Player p)||!p.getUniqueId().equals(h.viewer)||!e.isLeftClick()||e.isShiftClick())return;
            int slot=e.getRawSlot();if(slot<0||slot>=h.inv.getSize())return;
            Bukkit.getScheduler().runTask(this,()->{
                if(!p.isOnline()||p.getOpenInventory().getTopInventory().getHolder()!=h)return;
                if(h.screen==Screen.LIST){
                    if(h.slots.containsKey(slot))confirm(p,h.page,h.slots.get(slot));
                    else if(slot==45&&h.page>0)open(p,h.page-1);
                    else if(slot==53&&(h.page+1)*PAGE_SIZE<catalog().size())open(p,h.page+1);
                }else if(slot==11){claim(p,h.choice);p.closeInventory();}
                else if(slot==15)open(p,h.page);
            });return;
        }
        if(!(e.getWhoClicked() instanceof Player p))return;
        ItemStack current=e.getCurrentItem(),cursor=e.getCursor();
        ItemStack hotbar=e.getHotbarButton()>=0?p.getInventory().getItem(e.getHotbarButton()):null;
        ItemStack offhand=e.getClick()==ClickType.SWAP_OFFHAND?p.getInventory().getItemInOffHand():null;
        boolean restricted=transferRestricted(p,current)||transferRestricted(p,cursor)||transferRestricted(p,hotbar)||transferRestricted(p,offhand);
        if(!restricted)return;
        boolean external=e.getView().getTopInventory().getType()!=InventoryType.CRAFTING;
        boolean craft=e.getClickedInventory()!=null&&e.getClickedInventory().getType()==InventoryType.CRAFTING;
        boolean forbidden=e.getAction()==InventoryAction.DROP_ALL_CURSOR||e.getAction()==InventoryAction.DROP_ONE_CURSOR||
            e.getAction()==InventoryAction.DROP_ALL_SLOT||e.getAction()==InventoryAction.DROP_ONE_SLOT||
            e.getAction()==InventoryAction.CLONE_STACK||e.getAction()==InventoryAction.COLLECT_TO_CURSOR;
        if(external||craft||forbidden)e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST)
    public void drag(InventoryDragEvent e){
        if(e.getView().getTopInventory().getHolder() instanceof Panel){e.setCancelled(true);return;}
        if(!(e.getWhoClicked() instanceof Player p)||!transferRestricted(p,e.getOldCursor()))return;
        if(e.getRawSlots().stream().anyMatch(s->s<e.getView().getTopInventory().getSize()))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void drop(PlayerDropItemEvent e){
        if(transferRestricted(e.getPlayer(),e.getItemDrop().getItemStack())){
            e.setCancelled(true);e.getPlayer().sendMessage(ChatColor.RED+"Vault weapons can't be dropped or traded.");
        }
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void pickup(EntityPickupItemEvent e){
        if(!(e.getEntity() instanceof Player p))return;
        ItemStack i=e.getItem().getItemStack();
        if(denied(p,i)||(tagged(i)&&hasSerial(p,read(i,serialKey))))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void hopper(InventoryPickupItemEvent e){if(anyRestricted(e.getItem().getItemStack()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void inventoryTransfer(InventoryMoveItemEvent e){if(anyRestricted(e.getItem()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.LOWEST)
    public void interact(PlayerInteractEvent e){if(denied(e.getPlayer(),e.getItem()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.LOWEST)
    public void interactEntity(PlayerInteractEntityEvent e){
        ItemStack i=e.getPlayer().getInventory().getItem(e.getHand());
        if(denied(e.getPlayer(),i)||(transferRestricted(e.getPlayer(),i)&&(e.getRightClicked() instanceof ItemFrame||e.getRightClicked() instanceof ArmorStand)))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void armorStand(PlayerArmorStandManipulateEvent e){
        if(transferRestricted(e.getPlayer(),e.getPlayerItem())||transferRestricted(e.getPlayer(),e.getArmorStandItem()))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void place(BlockPlaceEvent e){if(transferRestricted(e.getPlayer(),e.getItemInHand()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.LOWEST,ignoreCancelled=true)
    public void damage(EntityDamageByEntityEvent e){
        if(e.getDamager() instanceof Player p&&denied(p,p.getInventory().getItemInMainHand()))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.LOWEST,ignoreCancelled=true)
    public void shoot(EntityShootBowEvent e){if(e.getEntity() instanceof Player p&&denied(p,e.getBow()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true)
    public void held(PlayerItemHeldEvent e){if(denied(e.getPlayer(),e.getPlayer().getInventory().getItem(e.getNewSlot())))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.LOWEST,ignoreCancelled=true)
    public void swap(PlayerSwapHandItemsEvent e){if(denied(e.getPlayer(),e.getMainHandItem())||denied(e.getPlayer(),e.getOffHandItem()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST)
    public void death(PlayerDeathEvent e){
        if(e.getKeepInventory()||!getConfig().getBoolean("keep-claimed-weapons-on-death",true))return;
        Set<String> kept=new HashSet<>();
        for(ItemStack i:e.getItemsToKeep())if(tagged(i))kept.add(read(i,serialKey));
        Iterator<ItemStack> iterator=e.getDrops().iterator();
        while(iterator.hasNext()){
            ItemStack i=iterator.next();
            if(owned(e.getEntity(),i)){
                if(kept.add(read(i,serialKey)))e.getItemsToKeep().add(i);
                iterator.remove();
            }else if(preview(i))iterator.remove();
        }
    }
    private void add(CommandSender sender,String id){
        if(!connect()){sender.sendMessage("MythicMobs is not available.");return;}
        if(id==null||id.isBlank()||generate(id)==null){sender.sendMessage("Not a recognized MythicMobs item ID; use /wp ids or hold one and /wp add.");return;}
        List<String> oldCatalog=catalog();Set<String> oldRegistered=registered();
        if(oldCatalog.contains(id)){sender.sendMessage("Already visible in /weapons.");return;}
        List<String> next=new ArrayList<>(oldCatalog);next.add(id);Set<String> reg=new LinkedHashSet<>(oldRegistered);reg.add(id);
        data.set("catalog",next);data.set("registered",new ArrayList<>(reg));
        if(!save()){data.set("catalog",oldCatalog);data.set("registered",new ArrayList<>(oldRegistered));sender.sendMessage("Could not save.");return;}
        sender.sendMessage(ChatColor.GREEN+"Added "+id+" to /weapons.");
    }
    private void hide(CommandSender sender,String id){
        List<String> before=catalog();if(!before.contains(id)){sender.sendMessage("Not in the active catalog.");return;}
        List<String> after=new ArrayList<>(before);after.remove(id);data.set("catalog",after);
        if(!save()){data.set("catalog",before);sender.sendMessage("Could not save.");return;}
        sender.sendMessage("Hidden "+id+". Existing claims and protection remain.");
    }
    private void give(CommandSender sender,Player target,int amount){
        int free=0;for(ItemStack i:target.getInventory().getStorageContents())if(i==null||i.getType().isAir())free++;
        if(amount<1||amount>20||free<amount){sender.sendMessage("Use 1–20 tokens; target needs that many empty slots.");return;}
        List<String> ids=new ArrayList<>();
        for(int i=0;i<amount;i++){String id=UUID.randomUUID().toString();ids.add(id);data.set("tokens."+id,true);}
        if(!save()){for(String id:ids)data.set("tokens."+id,null);sender.sendMessage("Could not save tokens.");return;}
        for(String id:ids)target.getInventory().addItem(token(id));
        sender.sendMessage(ChatColor.GREEN+"Issued "+amount+" Weapon Claim Token(s) to "+target.getName()+".");
        target.sendMessage(ChatColor.LIGHT_PURPLE+"Received "+amount+" Weapon Claim Token(s)! Open /weapons.");
    }
    private void listIds(CommandSender sender,int page){
        if(!connect()){sender.sendMessage("MythicMobs is not available.");return;}
        List<String> ids=names();int max=Math.max(1,(ids.size()+14)/15);page=Math.max(1,Math.min(max,page));
        sender.sendMessage(ChatColor.GOLD+"MythicMobs item IDs • page "+page+"/"+max);
        if(ids.isEmpty())sender.sendMessage("No items found.");
        for(String id:ids.subList(Math.min(ids.size(),(page-1)*15),Math.min(ids.size(),page*15)))sender.sendMessage(id);
        if(page<max)sender.sendMessage("/wp ids "+(page+1)+" for next page.");
    }
    @Override public boolean onCommand(CommandSender sender,Command cmd,String label,String[] args){
        if(cmd.getName().equalsIgnoreCase("weapons")){
            if(sender instanceof Player p)open(p,0);else sender.sendMessage("Players only.");return true;
        }
        if(!sender.hasPermission(ADMIN)){sender.sendMessage("No permission.");return true;}
        if(args.length==0){sender.sendMessage("/wp add [id] | /wp hide <id> | /wp show <id> | /wp list | /wp ids [page] | /wp token <player> [amount] | /wp inspect <player>");return true;}
        String sub=args[0].toLowerCase(Locale.ROOT);
        switch(sub){
            case "add","show"->{
                if(!connect()){sender.sendMessage("MythicMobs is not available.");break;}
                if(args.length>=2)add(sender,args[1]);
                else if(sub.equals("add")&&sender instanceof Player p)add(sender,identify(p.getInventory().getItemInMainHand()));
                else sender.sendMessage("/wp add <exact MythicMobs ID>");
            }
            case "hide"->{if(args.length==2)hide(sender,args[1]);else sender.sendMessage("/wp hide <id>");}
            case "list"->sender.sendMessage("Visible weapons ("+catalog().size()+"): "+String.join(", ",catalog()));
            case "ids"->{int page=1;try{if(args.length>=2)page=Integer.parseInt(args[1]);}catch(NumberFormatException ignored){}listIds(sender,page);}
            case "token"->{
                if(args.length<2||args.length>3){sender.sendMessage("/wp token <online-player> [amount]");break;}
                Player target=Bukkit.getPlayerExact(args[1]);int amount=1;
                try{if(args.length==3)amount=Integer.parseInt(args[2]);}catch(NumberFormatException e){sender.sendMessage("Amount must be a number.");break;}
                if(target==null){sender.sendMessage("Player must be online.");break;}give(sender,target,amount);
            }
            case "inspect"->{
                if(args.length!=2){sender.sendMessage("/wp inspect <online-player>");break;}
                Player target=Bukkit.getPlayerExact(args[1]);
                if(target==null){sender.sendMessage("Player must be online.");break;}
                sender.sendMessage(target.getName()+" claimed "+claims(target).size()+": "+String.join(", ",claims(target))+" | Tokens: "+tokenCount(target));
            }
            default->sender.sendMessage("Use /wp for help.");
        }
        return true;
    }
    @Override public List<String> onTabComplete(CommandSender sender,Command c,String alias,String[] args){
        if(!c.getName().equalsIgnoreCase("wp")||!sender.hasPermission(ADMIN))return List.of();
        if(args.length==1)return filter(List.of("add","hide","show","list","ids","token","inspect"),args[0]);
        if(args.length==2&&(args[0].equalsIgnoreCase("token")||args[0].equalsIgnoreCase("inspect")))return null;
        if(args.length==2&&args[0].equalsIgnoreCase("hide"))return filter(catalog(),args[1]);
        if(args.length==2&&(args[0].equalsIgnoreCase("add")||args[0].equalsIgnoreCase("show")))return filter(names(),args[1]);
        return List.of();
    }
    private List<String> filter(Collection<String> list,String prefix){return list.stream().filter(i->i.toLowerCase(Locale.ROOT).startsWith(prefix.toLowerCase(Locale.ROOT))).limit(60).toList();}
}
