package com.xinantown.quest.persistence;

import com.xinantown.quest.model.Quest;
import com.xinantown.quest.model.QuestStatus;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * {@link QuestStore} 的 YAML 实现：{@code quests.<uuid>.<字段>}。
 *
 * <p>落盘格式与抽接缝前逐键一致 —— 字段名、缺省值、容错分支都不许改，
 * 否则老存档会静默丢字段。历史条目（没有 townId/townName 键）读出来是 {@code null}，
 * 即「无归属城邦委托」：数据保留、不静默丢弃。
 */
public class YamlQuestStore implements QuestStore {

    private final Logger logger;
    private final File dataFile;

    public YamlQuestStore(File dataFile, Logger logger) {
        this.dataFile = dataFile;
        this.logger = logger;
    }

    @Override
    public List<Quest> loadAll() {
        List<Quest> result = new ArrayList<>();
        if (!dataFile.exists()) return result;

        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(dataFile);
        ConfigurationSection sec = cfg.getConfigurationSection("quests");
        if (sec == null) return result;

        for (String key : sec.getKeys(false)) {
            ConfigurationSection q = sec.getConfigurationSection(key);
            if (q == null) continue;
            try {
                result.add(new Quest(
                        UUID.fromString(key),
                        q.getString("title", ""),
                        UUID.fromString(q.getString("publisherId", "")),
                        q.getString("publisherName", ""),
                        q.getBoolean("isTownQuest", false),
                        q.getString("questType", "material"),
                        q.getString("description", ""),
                        q.getDouble("reward", 0),
                        q.getDouble("deposit", 0),
                        q.getLong("acceptDeadline", 0),
                        q.getLong("completeDeadline", 0),
                        QuestStatus.valueOf(q.getString("status", "OPEN")),
                        q.contains("acceptorId") ? UUID.fromString(q.getString("acceptorId")) : null,
                        q.getString("acceptorName", null),
                        q.getBoolean("isTownAcceptor", false),
                        q.getInt("rejectCount", 0),
                        // 城邦归属（A10）：改造前落盘的数据没有这两个键 ⇒ null ⇒ 「无归属城邦委托」，
                        // 数据保留、不静默丢弃（可见性/代表权规则见 QuestTownPolicy）。
                        q.getString("townId", null),
                        q.getString("townName", null)));
            } catch (Exception e) {
                logger.warning("Skipping invalid quest entry: " + key);
            }
        }
        return result;
    }

    @Override
    public void saveAll(List<Quest> quests) {
        YamlConfiguration cfg = new YamlConfiguration();
        ConfigurationSection sec = cfg.createSection("quests");
        for (Quest q : quests) {
            ConfigurationSection qs = sec.createSection(q.id().toString());
            qs.set("title", q.title());
            qs.set("publisherId", q.publisherId().toString());
            qs.set("publisherName", q.publisherName());
            qs.set("isTownQuest", q.isTownQuest());
            qs.set("questType", q.questType());
            qs.set("description", q.description());
            qs.set("reward", q.reward());
            qs.set("deposit", q.deposit());
            qs.set("acceptDeadline", q.acceptDeadline());
            qs.set("completeDeadline", q.completeDeadline());
            qs.set("status", q.status().name());
            if (q.acceptorId() != null) qs.set("acceptorId", q.acceptorId().toString());
            if (q.acceptorName() != null) qs.set("acceptorName", q.acceptorName());
            qs.set("isTownAcceptor", q.isTownAcceptor());
            qs.set("rejectCount", q.rejectCount());
            if (q.townId() != null) qs.set("townId", q.townId());
            if (q.townName() != null) qs.set("townName", q.townName());
        }
        try { cfg.save(dataFile); } catch (IOException e) {
            logger.severe("Failed to save quests: " + e.getMessage());
        }
    }
}
