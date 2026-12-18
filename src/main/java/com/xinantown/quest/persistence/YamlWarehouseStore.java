package com.xinantown.quest.persistence;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * {@link WarehouseStore} 的 YAML 实现：每条委托一个 {@code warehouses/<questId>.yml}，
 * 槽位键 → Base64 序列化字节。
 *
 * <p>读取保留了旧 {@link ConfigurationSection} 分支：早期版本用
 * {@code ItemStack} 对象直接写进 yml，老存档里那些槽位是嵌套段而不是字符串，
 * 删掉这个分支等于让老仓库里的物品全部消失。
 */
public class YamlWarehouseStore implements WarehouseStore {

    private final Logger logger;
    private final File folder;

    public YamlWarehouseStore(File dataFolder, Logger logger) {
        this.folder = new File(dataFolder, "warehouses");
        this.logger = logger;
        if (!this.folder.exists()) this.folder.mkdirs();
    }

    @Override
    public Map<Integer, ItemStack> load(UUID questId) {
        Map<Integer, ItemStack> items = new LinkedHashMap<>();
        File f = new File(folder, questId + ".yml");
        if (!f.exists()) return items;

        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(f);
        for (String key : cfg.getKeys(false)) {
            try {
                int slot = Integer.parseInt(key);
                Object raw = cfg.get(key);
                ItemStack item;
                if (raw instanceof String s && !s.isEmpty()) {
                    item = ItemStack.deserializeBytes(Base64.getDecoder().decode(s));
                } else if (raw instanceof ConfigurationSection) {
                    item = cfg.getItemStack(key);
                } else {
                    item = null;
                }
                if (item != null && item.getType() != org.bukkit.Material.AIR) {
                    items.put(slot, item);
                }
            } catch (Exception ex) {
                logger.warning("Failed to load warehouse item at slot " + key + ": " + ex.getMessage());
            }
        }
        return items;
    }

    @Override
    public void save(UUID questId, Map<Integer, ItemStack> items) {
        YamlConfiguration cfg = new YamlConfiguration();
        for (var e : items.entrySet()) {
            if (e.getValue() != null && e.getValue().getType() != org.bukkit.Material.AIR) {
                try {
                    cfg.set(String.valueOf(e.getKey()), Base64.getEncoder().encodeToString(e.getValue().clone().serializeAsBytes()));
                } catch (Exception ex) {
                    logger.warning("Failed to serialize warehouse item at slot " + e.getKey() + ": " + ex.getMessage());
                }
            }
        }
        try { cfg.save(new File(folder, questId + ".yml")); } catch (IOException ex) {
            logger.severe("Failed to save warehouse: " + ex.getMessage());
        }
    }

    @Override
    public void delete(UUID questId) {
        File f = new File(folder, questId + ".yml");
        if (f.exists()) f.delete();
    }
}
