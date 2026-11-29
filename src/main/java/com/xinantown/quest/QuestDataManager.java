package com.xinantown.quest;

import com.xinantown.quest.model.Quest;
import com.xinantown.quest.persistence.QuestStore;
import com.xinantown.quest.persistence.YamlQuestStore;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/**
 * 委托数据的门面：缓存 + 变更回调。
 *
 * <p>落盘细节交给 {@link QuestStore}（生产用 {@link YamlQuestStore}），
 * 本类只负责「读一次进缓存、写就整体覆盖、写完通知」。
 */
public class QuestDataManager {

    private final Logger logger;
    private final QuestStore store;
    private List<Quest> cache;
    /**
     * 委托数据变更回调。所有委托状态变更都必然经过 {@link #saveAll}，因此这是本插件
     * 「委托事实发生变化」的完整信号（用于唤醒依赖委托状态的检测，避免无条件轮询）。
     */
    private volatile Runnable changeListener;

    public QuestDataManager(File dataFile, Logger logger) {
        this(new YamlQuestStore(dataFile, logger), logger);
    }

    /** 注入口：测试用内存实现替换落盘介质，生产装配不经过这里。 */
    QuestDataManager(QuestStore store, Logger logger) {
        this.store = store;
        this.logger = logger;
    }


    /**
     * 注册委托数据变更回调；每次成功写入后调用一次。
     *
     * <p>回调抛出的异常会被吞掉并记日志，不会影响委托本身的保存行为。
     *
     * @param listener 回调，传 {@code null} 表示取消注册
     */
    public void setChangeListener(Runnable listener) {
        this.changeListener = listener;
    }

    public synchronized List<Quest> loadAll() {
        if (cache != null) return new ArrayList<>(cache);
        // 防御性拷贝：store 可能把内部列表直接交出来，缓存不能是它的别名。
        cache = new ArrayList<>(store.loadAll());
        return new ArrayList<>(cache);
    }

    public synchronized void saveAll(List<Quest> quests) {
        this.cache = new ArrayList<>(quests);
        store.saveAll(quests);
        notifyChanged();
    }

    private void notifyChanged() {
        Runnable listener = changeListener;
        if (listener == null) return;
        try {
            listener.run();
        } catch (RuntimeException failure) {
            logger.warning("Quest change listener failed: " + failure);
        }
    }
}
