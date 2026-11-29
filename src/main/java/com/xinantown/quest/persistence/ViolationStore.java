package com.xinantown.quest.persistence;

import java.util.Map;

/**
 * 城邦违约记录的持久化接缝。
 *
 * <p>键是<b>小写</b>城邦名（调用方负责统一大小写）；记录只含计数与解禁时刻，
 * 「违约后如何提示玩家、如何判封禁」属于领域逻辑，不在存储层。
 *
 * <h2>换 SQLite 时这个接口要怎么重构</h2>
 *
 * <p>{@link #load()} / {@link #save(Map)} 是「整表读出 + 整表覆盖」的 YAML 形状，
 * 只能整体搬运全量记录。迁移到 SQLite 时应改成按主键的行操作：
 * {@code violations(town_key TEXT PRIMARY KEY, count INTEGER, banned_until INTEGER)} 上的
 * {@code upsert(String, Record)} / {@code delete(String)} / {@code findAll()}；
 * 整表覆盖只留给导入/修复入口。保留整表 {@code save} 的 SQLite 实现等于每次清理一条
 * 过期记录都全表重写。
 */
public interface ViolationStore {

    /** 读取全部违约记录；没有数据时返回空表，不返回 {@code null}。 */
    Map<String, Record> load();

    /**
     * 以给定记录表整体覆盖存储。
     *
     * <p><b>整表覆盖</b>：实现先清空再全量写入，无法表达「只更新一座城邦」；
     * SQLite 下的重构方向见类注释。
     *
     * <p><b>失败语义</b>：实现<b>不得</b>向调用方抛异常 —— 写失败须记日志并放弃本次写入。
     * 调用方（{@code ViolationManager}）是「先改内存记录、再整体落盘」，异常会让内存里
     * 已经解除的封禁在磁盘上仍是旧值；现有 {@code Yaml*Store} 即吞掉 IO 异常 + 记 severe
     * 日志 + 正常返回。
     */
    void save(Map<String, Record> records);

    /**
     * 单座城邦的违约状态。
     *
     * @param count       累计违约次数
     * @param bannedUntil 解禁时刻（epoch ms），{@code 0} 表示无记录
     */
    record Record(int count, long bannedUntil) {
    }
}
