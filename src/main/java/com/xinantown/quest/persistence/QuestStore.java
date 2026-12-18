package com.xinantown.quest.persistence;

import com.xinantown.quest.model.Quest;

import java.util.List;

/**
 * 委托数据的持久化接缝。
 *
 * <p>只描述「委托集合怎么存取」，不描述存在哪里。YAML 只是其中一种实现
 * （见 {@code YamlQuestStore}），测试可注入内存实现，业务类与存储介质因此解耦。
 *
 * <h2>换 SQLite 时这个接口要怎么重构</h2>
 *
 * <p>{@link #saveAll(List)} 是<b>整表覆盖</b>（先清空再全量写入），只能表达「把当前全部
 * 委托原样落一份快照」，无法表达「只改一条委托」。所以迁移到 SQLite 时<b>不能原样搬过去</b>：
 * 应拆成按主键的增量方法 —— 日常写入用 {@code upsert(Quest)} / {@code deleteById(UUID)}，
 * 读取用 {@code findAll()}；整表覆盖只保留给「首次导入 / 事故修复」这类运维入口，
 * 并在单个事务里完成。若硬保留 {@code saveAll}，SQLite 实现只能用
 * {@code DELETE FROM quests} + 全量 insert 来模拟，写放大且会与并发读打架。
 */
public interface QuestStore {

    /** 读取全部委托；没有数据时返回空列表，不返回 {@code null}。 */
    List<Quest> loadAll();

    /**
     * 以给定列表整体覆盖存储。
     *
     * <p><b>整表覆盖</b>：实现先清空再全量写入；SQLite 下的重构方向见类注释。
     *
     * <p><b>失败语义</b>：实现<b>不得</b>向调用方抛异常 —— 写失败须记日志并放弃本次写入。
     * 调用方（{@code QuestDataManager.saveAll}）的顺序是「先换内存缓存 → 写盘 → 通知监听者」，
     * 抛异常会让内存与磁盘停在半截状态、并且通知发不出去；现有 {@code Yaml*Store} 的做法是
     * 吞掉 IO 异常 + 记 severe 日志 + 正常返回。
     */
    void saveAll(List<Quest> quests);
}
