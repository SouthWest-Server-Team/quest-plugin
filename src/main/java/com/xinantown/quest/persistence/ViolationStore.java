package com.xinantown.quest.persistence;

import java.util.Map;

/**
 * 城邦违约记录的持久化接缝。
 *
 * <p>键是<b>小写</b>城邦名（调用方负责统一大小写）；记录只含计数与解禁时刻，
 * 「违约后如何提示玩家、如何判封禁」属于领域逻辑，不在存储层。
 */
public interface ViolationStore {

    /** 读取全部违约记录；没有数据时返回空表，不返回 {@code null}。 */
    Map<String, Record> load();

    /** 以给定记录表整体覆盖存储。 */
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
