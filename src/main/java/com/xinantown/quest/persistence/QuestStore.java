package com.xinantown.quest.persistence;

import com.xinantown.quest.model.Quest;

import java.util.List;

/**
 * 委托数据的持久化接缝。
 *
 * <p>只描述「委托集合怎么存取」，不描述存在哪里。YAML 只是其中一种实现
 * （见 {@code YamlQuestStore}），测试可注入内存实现，业务类与存储介质因此解耦。
 */
public interface QuestStore {

    /** 读取全部委托；没有数据时返回空列表，不返回 {@code null}。 */
    List<Quest> loadAll();

    /** 以给定列表整体覆盖存储。 */
    void saveAll(List<Quest> quests);
}
