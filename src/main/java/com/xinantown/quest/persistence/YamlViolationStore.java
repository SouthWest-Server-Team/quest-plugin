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
 * <p>源码里写的是<b>点路径</b>（{@code set(key + ".count", ...)}），但 Bukkit 的
 * {@code YamlConfiguration} 会把它展开成<b>嵌套段</b>再落盘 —— 真实字节是：
 * <pre>
 * alpha:
 *   count: 2
 *   bannedUntil: 123456789
 * </pre>
 * 读回同样用点路径（{@code getInt(key + ".count")} / {@code getLong(key + ".bannedUntil")}）：
 * 点路径对「嵌套段」和「人工写成一行 {@code alpha.count: 2} 的扁平文件」都成立，
 * 所以老文件两种形态都读得出来（见 {@code PersistenceSeamTest} 的两条兼容用例）。
 *
 * <p><b>不要</b>把它改成 {@code createSection(城邦名)} 再用 {@code getConfigurationSection} 逐键读：
 * 现在这种点路径写法才是与抽接缝前逐字节一致的形态。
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
