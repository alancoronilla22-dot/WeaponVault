package com.weaponvault;

import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import java.lang.reflect.Method;
import java.util.*;

/** Runtime bridge to the installed MythicMobs API; no third-party files are bundled. */
final class MythicBridge {
    private final Plugin plugin;
    private final Object manager;
    private final Method getItem,getStack,getType,getNames;
    MythicBridge(Plugin plugin) throws ReflectiveOperationException {
        this.plugin=plugin;
        manager=Objects.requireNonNull(plugin.getClass().getMethod("getItemManager").invoke(plugin),"Mythic item manager is null");
        Class<?> type=manager.getClass();
        getItem=type.getMethod("getItem",String.class);
        getStack=type.getMethod("getItemStack",String.class,int.class);
        getType=type.getMethod("getMythicTypeFromItem",ItemStack.class);
        getNames=type.getMethod("getItemNames");
    }
    boolean active(){return plugin.isEnabled();}
    ItemStack generate(String id) throws ReflectiveOperationException {
        Object def=getItem.invoke(manager,id);
        if(!(def instanceof Optional<?> optional)||optional.isEmpty()) return null;
        Object result=getStack.invoke(manager,id,1);
        if(!(result instanceof ItemStack item)||item.getType().isAir()) return null;
        item=item.clone();item.setAmount(1);
        return id.equals(identify(item))?item:null;
    }
    String identify(ItemStack item) throws ReflectiveOperationException {
        if(item==null||item.getType().isAir()||!item.hasItemMeta()) return null;
        Object result=getType.invoke(manager,item);
        if(result instanceof String name&&!name.isBlank()) return name;
        return null;
    }
    List<String> names() throws ReflectiveOperationException {
        Object result=getNames.invoke(manager);
        if(!(result instanceof Collection<?> names)) return List.of();
        return names.stream().filter(String.class::isInstance).map(String.class::cast).sorted().toList();
    }
}
