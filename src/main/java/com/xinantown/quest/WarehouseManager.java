package com.xinantown.quest;

import com.xinantown.quest.persistence.WarehouseStore;
import com.xinantown.quest.persistence.YamlWarehouseStore;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.util.*;
import java.util.logging.Logger;

/**
 * Persists shared warehouse contents per quest.
 *
 * <p>落盘细节交给 {@link WarehouseStore}（生产用 {@link YamlWarehouseStore}）；
 * 本类只做参数转交，物品序列化格式属于存储实现。
 */
public class WarehouseManager {

    private final Logger logger;
    private final WarehouseStore store;

    public WarehouseManager(File dataFolder, Logger logger) {
        this(new YamlWarehouseStore(dataFolder, logger), logger);
    }

    /** 注入口：测试用内存实现替换落盘介质，生产装配不经过这里。 */
    WarehouseManager(WarehouseStore store, Logger logger) {
        this.store = store;
        this.logger = logger;
    }

    public Map<Integer, ItemStack> load(UUID questId) {
        return store.load(questId);
    }

    public void save(UUID questId, Map<Integer, ItemStack> items) {
        store.save(questId, items);
    }

    public void delete(UUID questId) {
        store.delete(questId);
    }
}
