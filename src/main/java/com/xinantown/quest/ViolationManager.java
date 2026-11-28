package com.xinantown.quest;

import com.xinantown.quest.persistence.ViolationStore;
import com.xinantown.quest.persistence.YamlViolationStore;
import org.bukkit.entity.Player;

import java.io.File;
import java.util.*;
import java.util.logging.Logger;

/**
 * Tracks violation counts per town for CasusBelli integration.
 * Violated towns cannot accept town quests for 1 day × violationCount.
 *
 * <p>落盘交给 {@link ViolationStore}（生产用 {@link YamlViolationStore}）；
 * 计数与封禁时长是领域规则，提示玩家也是领域行为，都不进存储层。
 */
public class ViolationManager {

    private final Logger logger;
    private final ViolationStore store;
    private final Map<String, ViolationRecord> records = new HashMap<>();

    public ViolationManager(File dataFolder, Logger logger) {
        this(new YamlViolationStore(dataFolder, logger), logger);
    }

    /** 注入口：测试用内存实现替换落盘介质，生产装配不经过这里。 */
    ViolationManager(ViolationStore store, Logger logger) {
        this.store = store;
        this.logger = logger;
        load();
    }

    public void addViolation(String townName) {
        ViolationRecord r = records.computeIfAbsent(townName.toLowerCase(), k -> new ViolationRecord());
        r.count++;
        r.bannedUntil = System.currentTimeMillis() + 86400000L * r.count; // 1 day × N
        save();
    }

    public boolean isBanned(String townName) {
        ViolationRecord r = records.get(townName.toLowerCase());
        if (r == null) return false;
        if (System.currentTimeMillis() >= r.bannedUntil) {
            records.remove(townName.toLowerCase());
            save();
            return false;
        }
        return true;
    }

    public long getBanEnd(String townName) {
        ViolationRecord r = records.get(townName.toLowerCase());
        return r != null ? r.bannedUntil : 0;
    }

    public void notifyViolation(String townName, Player player) {
        long end = getBanEnd(townName);
        if (end > 0) {
            long hours = (end - System.currentTimeMillis()) / 3600000;
            if (player != null) {
                player.sendMessage("§c[违约] 城邦 " + townName + " 处于违约状态，剩余 " + hours + " 小时，无法接取城邦委托。");
            }
        }
    }

    private void load() {
        records.clear();
        for (var e : store.load().entrySet()) {
            ViolationRecord r = new ViolationRecord();
            r.count = e.getValue().count();
            r.bannedUntil = e.getValue().bannedUntil();
            records.put(e.getKey(), r);
        }
    }

    private void save() {
        // 存储层只认不可变记录：先快照再交出去，避免它持有本类可变字段的引用。
        Map<String, ViolationStore.Record> snapshot = new LinkedHashMap<>();
        for (var e : records.entrySet()) {
            snapshot.put(e.getKey(), new ViolationStore.Record(e.getValue().count, e.getValue().bannedUntil));
        }
        store.save(snapshot);
    }

    private static class ViolationRecord {
        int count;
        long bannedUntil;
    }
}
