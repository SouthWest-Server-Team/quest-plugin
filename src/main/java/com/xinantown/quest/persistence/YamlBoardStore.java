package com.xinantown.quest.persistence;

import com.xinantown.quest.model.Board;
import com.xinantown.quest.model.QuestFilter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Logger;

/**
 * {@link BoardStore} 的 YAML 实现：{@code _next_id} / {@code _next_group_id} / {@code boards.<id>.<字段>}。
 *
 * <p>计数器与板子必须一起读写：只存板子会让重启后新建的板子复用旧 id。
 * 历史板子没有 {@code townId} 键 ⇒ 读成 {@code null}（未绑定城邦），保留而不是丢弃。
 */
public class YamlBoardStore implements BoardStore {

    private final Logger logger;
    private final File file;

    public YamlBoardStore(File dataFolder, Logger logger) {
        this.file = new File(dataFolder, "boards.yml");
        this.logger = logger;
    }

    @Override
    public Snapshot load() {
        Map<String, Board> boards = new LinkedHashMap<>();
        if (!file.exists()) return new Snapshot(boards, 1, 1);

        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);

        int nextId = cfg.getInt("_next_id", 1);
        int nextGroupId = cfg.getInt("_next_group_id", 1);

        ConfigurationSection boardsSec = cfg.getConfigurationSection("boards");
        if (boardsSec == null) return new Snapshot(boards, nextId, nextGroupId);

        for (String id : boardsSec.getKeys(false)) {
            ConfigurationSection s = boardsSec.getConfigurationSection(id);
            if (s == null) continue;
            Board board = new Board(id,
                    s.getString("world", "world"),
                    s.getInt("x"), s.getInt("y"), s.getInt("z"),
                    s.getString("type", "display"),
                    s.getInt("group_id", 0),
                    QuestFilter.fromString(s.getString("quest_filter", null)),
                    // 城邦绑定（A10）：改造前落盘的板子没有该键 ⇒ null ⇒ 未绑定
                    s.getString("townId", null));
            boards.put(id, board);
        }
        return new Snapshot(boards, nextId, nextGroupId);
    }

    @Override
    public void save(Snapshot snapshot) {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("_next_id", snapshot.nextId());
        cfg.set("_next_group_id", snapshot.nextGroupId());

        ConfigurationSection boardsSec = cfg.createSection("boards");
        for (var e : snapshot.boards().entrySet()) {
            ConfigurationSection s = boardsSec.createSection(e.getKey());
            Board b = e.getValue();
            s.set("world", b.world());
            s.set("x", b.x()); s.set("y", b.y()); s.set("z", b.z());
            s.set("type", b.type());
            s.set("group_id", b.groupId());
            s.set("quest_filter", b.questFilter().name());
            if (b.townId() != null) s.set("townId", b.townId());
        }

        try { cfg.save(file); } catch (IOException ex) {
            logger.severe("Failed to save boards.yml: " + ex.getMessage());
        }
    }
}
