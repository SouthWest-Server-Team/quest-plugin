package com.xinantown.quest.persistence;

import com.xinantown.quest.model.Board;

import java.util.Map;

/**
 * 告示板数据的持久化接缝。
 *
 * <p>板子与两个自增计数器（{@code nextId} / {@code nextGroupId}）是一份不可拆的快照：
 * 只存板子会让重启后的新建板子复用旧 id，所以两者必须同时读写。
 */
public interface BoardStore {

    /** 读取全部板子与计数器；没有数据时返回空快照（计数器为 1），不返回 {@code null}。 */
    Snapshot load();

    /** 以给定快照整体覆盖存储。 */
    void save(Snapshot snapshot);

    /**
     * 一份完整的板子持久化快照。
     *
     * @param boards       id → 板子，顺序需与写入时一致
     * @param nextId       下一个板子编号
     * @param nextGroupId  下一个分组编号
     */
    record Snapshot(Map<String, Board> boards, int nextId, int nextGroupId) {
    }
}
