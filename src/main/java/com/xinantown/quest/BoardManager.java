package com.xinantown.quest;

import com.xinantown.quest.model.Board;
import com.xinantown.quest.model.QuestFilter;
import com.xinantown.quest.persistence.BoardStore;
import com.xinantown.quest.persistence.YamlBoardStore;
import org.bukkit.Location;

import java.io.File;
import java.util.*;
import java.util.logging.Logger;

/**
 * Manages quest bulletin board placement and persistence.
 *
 * <p>落盘细节交给 {@link BoardStore}（生产用 {@link YamlBoardStore}）；
 * 分组重算（BFS 连片）是领域逻辑，仍在本类，不进存储层。
 */
public class BoardManager {

    private final Logger logger;
    private final BoardStore store;
    private final Map<String, Board> boards = new LinkedHashMap<>(); // id → board
    private int nextId = 1;
    private int nextGroupId = 1;

    public BoardManager(File dataFolder, Logger logger) {
        this(new YamlBoardStore(dataFolder, logger), logger);
    }

    /** 注入口：测试用内存实现替换落盘介质，生产装配不经过这里。 */
    BoardManager(BoardStore store, Logger logger) {
        this.store = store;
        this.logger = logger;
        load();
    }

    // ==================== CRUD ====================

    /** Place a new board at the given location (not bound to any town). */
    public Board createBoard(Location loc, String type, QuestFilter questFilter) {
        return createBoard(loc, type, questFilter, null);
    }

    /**
     * Place a new board at the given location, bound to {@code townId}.
     *
     * @param townId owning town key (interaction-layer {@code TownId} text); {@code null} = 未绑定城邦，
     *               该板只轮播个人委托
     */
    public Board createBoard(Location loc, String type, QuestFilter questFilter, String townId) {
        String id = "board_" + (nextId++);
        int groupId = 0;
        if ("display".equals(type)) {
            groupId = nextGroupId++; // temporary, will be recalculated
        }
        Board board = new Board(id, loc.getWorld().getName(),
                loc.getBlockX(), loc.getBlockY(), loc.getBlockZ(), type, groupId, questFilter, townId);
        boards.put(id, board);
        recalculateGroups();
        save();
        return board;
    }

    /** Remove a board at the given location. Returns the removed board or null. */
    public Board removeBoard(Location loc) {
        for (var e : boards.entrySet()) {
            if (e.getValue().isAt(loc)) {
                Board removed = boards.remove(e.getKey());
                save();
                return removed;
            }
        }
        return null;
    }

    /** Find a board at the given location, or null. */
    public Board findBoard(Location loc) {
        for (Board b : boards.values()) {
            if (b.isAt(loc)) return b;
        }
        return null;
    }

    /** Get all display boards in a group. */
    public List<Board> getGroupBoards(int groupId) {
        List<Board> result = new ArrayList<>();
        for (Board b : boards.values()) {
            if (b.type().equals("display") && b.groupId() == groupId) result.add(b);
        }
        return result;
    }

    /** Get all display boards. */
    public List<Board> getDisplayBoards() {
        List<Board> result = new ArrayList<>();
        for (Board b : boards.values()) {
            if (b.isDisplay()) result.add(b);
        }
        return result;
    }

    /** Get all center boards. */
    public List<Board> getCenterBoards() {
        List<Board> result = new ArrayList<>();
        for (Board b : boards.values()) {
            if (b.isCenter()) result.add(b);
        }
        return result;
    }

    // ==================== Group detection ====================

    /**
     * Recalculate all display board groups using BFS ripple.
     * Starting from each unvisited display board, flood 4-directionally
     * to find all connected display boards. Each connected component gets a unique groupId.
     */
    public void recalculateGroups() {
        var displayBoards = getDisplayBoards();
        Set<String> visited = new HashSet<>();
        int groupId = 1;

        for (Board start : displayBoards) {
            String key = start.world() + ":" + start.x() + ":" + start.y() + ":" + start.z();
            if (visited.contains(key)) continue;

            // BFS from this start board
            Queue<Board> queue = new java.util.LinkedList<>();
            queue.add(start);
            visited.add(key);

            while (!queue.isEmpty()) {
                Board current = queue.poll();
                // Update group
                Board updated = new Board(current.id(), current.world(),
                        current.x(), current.y(), current.z(), current.type(), groupId, current.questFilter(),
                        current.townId());
                boards.put(current.id(), updated);

                // Check 4 neighbors
                for (Board neighbor : displayBoards) {
                    String nKey = neighbor.world() + ":" + neighbor.x() + ":" + neighbor.y() + ":" + neighbor.z();
                    if (visited.contains(nKey)) continue;
                    if (isAdjacentBoard(current, neighbor)) {
                        visited.add(nKey);
                        queue.add(neighbor);
                    }
                }
            }
            groupId++;
        }
        nextGroupId = groupId;
        save();
    }

    private boolean isAdjacentBoard(Board a, Board b) {
        if (!a.world().equals(b.world())) return false;
        int dx = Math.abs(a.x() - b.x());
        int dz = Math.abs(a.z() - b.z());
        return a.y() == b.y() && dx + dz == 1;
    }

    // ==================== Persistence ====================

    private void load() {
        BoardStore.Snapshot snapshot = store.load();
        nextId = snapshot.nextId();
        nextGroupId = snapshot.nextGroupId();
        boards.clear();
        boards.putAll(snapshot.boards());
    }

    private void save() {
        // 快照带上一份有序副本：store 只负责写，不许反向影响内存里的板子顺序。
        store.save(new BoardStore.Snapshot(new LinkedHashMap<>(boards), nextId, nextGroupId));
    }
}
