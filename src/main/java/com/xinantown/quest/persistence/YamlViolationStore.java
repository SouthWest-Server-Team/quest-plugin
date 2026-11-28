package com.xinantown.quest.persistence;

import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Logger;

/**
 * {@link ViolationStore} 的 YAML 实现：{@code <小写城邦名>.count} / {@code <小写城邦名>.bannedUntil}。
 *
 * <p>落盘是<b>扁平点路径</b>（{@code alpha.count}），不是嵌套段 —— 用
 * {@code getInt(key + ".count")} 逐键读、{@code set(key + ".count", ...)} 逐键写，
 * 与抽接缝前完全一致；改成嵌套段会让老文件读不出来。
 */
public class YamlViolationStore implements ViolationStore {

    private final Logger logger;
    private final File file;

    public YamlViolationStore(File dataFolder, Logger logger) {
        this.file = new File(dataFolder, "violations.yml");
        this.logger = logger;
    }

    @Override
    public Map<String, Record> load() {
        Map<String, Record> records = new LinkedHashMap<>();
        if (!file.exists()) return records;
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        for (String key : cfg.getKeys(false)) {
            int count = cfg.getInt(key + ".count", 0);
            long bannedUntil = cfg.getLong(key + ".bannedUntil", 0);
            records.put(key, new Record(count, bannedUntil));
        }
        return records;
    }

    @Override
    public void save(Map<String, Record> records) {
        YamlConfiguration cfg = new YamlConfiguration();
        for (var e : records.entrySet()) {
            cfg.set(e.getKey() + ".count", e.getValue().count());
            cfg.set(e.getKey() + ".bannedUntil", e.getValue().bannedUntil());
        }
        try { cfg.save(file); } catch (IOException ex) {
            logger.severe("Failed to save violations: " + ex.getMessage());
        }
    }
}
