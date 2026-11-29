package com.xinantown.quest.persistence;

import com.xinantown.quest.model.Board;

import java.util.Map;

/**
 * 告示板数据的持久化接缝。
 *
 * <p>板子与两个自增计数器（{@code nextId} / {@code nextGroupId}）是一份不可拆的快照：
 * 只存板子会让重启后的新建板子复用旧 id，所以两者必须同时读写。
 *
 * <h2>换 SQLite 时这个接口要怎么重构</h2>
 *
 * <p>本接口整体是 YAML 形状的<b>整快照</b>读写（{@link #load()} 一次取全量、{@link #save}
 * 一次覆盖全量），只有 YAML 这种「一个文件一份表」的介质才自然。迁移到 SQLite 时应拆成：
 * <ul>
 *   <li>板子表按 id 主键做 {@code upsert(Board)} / {@code deleteById(String)}；</li>
 *   <li>两个计数器单独一张表，用 {@code UPDATE counters SET value = value + 1} 在事务里取号，
 *       不能靠「读出来 +1 再写回去」；</li>
 *   <li>{@link Snapshot} 只保留为「一次性导出 / 导入」的 DTO，不再充当日常读写单位。</li>
 * </ul>
 */
public interface BoardStore {

    /** 读取全部板子与计数器；没有数据时返回空快照（计数器为 1），不返回 {@code null}。 */
    Snapshot load();

    /**
     * 以给定快照整体覆盖存储。
     *
     * <p><b>整快照覆盖</b>：SQLite 下的重构方向见类注释（拆成按 id 的增量写 + 事务取号）。
     *
     * <p><b>失败语义</b>：实现<b>不得</b>向调用方抛异常 —— 写失败须记日志并放弃本次写入。
     * 调用方已经把变更应用到内存（{@code boards} / 计数器），异常会让两者不一致，
     * 且 {@code BoardManager} 的增删方法没有回滚路径；现有 {@code Yaml*Store} 即吞掉
     * IO 异常 + 记 severe 日志 + 正常返回。
     */
    void save(Snapshot snapshot);

    /**
     * 一份完整的板子持久化快照。
     *
     * <p><b>换 SQLite 时这个类型要怎么重构</b>：它是「全表 + 计数器」打成一个值对象的整快照
     * 形状，只能整体读写，因此只应作为导出/导入 DTO 保留；日常读写要换成按 id 的行操作
     * （见接口注释）。把它当成 SQLite 的写入单位，就等于每次都全表重写。
     *
     * @param boards       id → 板子，顺序需与写入时一致
     * @param nextId       下一个板子编号
     * @param nextGroupId  下一个分组编号
     */
    record Snapshot(Map<String, Board> boards, int nextId, int nextGroupId) {
    }
}
