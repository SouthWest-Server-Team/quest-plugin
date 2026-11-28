package com.xinantown.quest;

import com.xinantown.quest.persistence.BoardStore;
import com.xinantown.quest.persistence.QuestStore;
import com.xinantown.quest.persistence.ViolationStore;
import com.xinantown.quest.persistence.WarehouseStore;

import java.util.logging.Logger;

/**
 * 测试专用：把「注入口」暴露给 {@code com.xinantown.quest.persistence} 包里的接缝测试。
 *
 * <p>四个 Manager 的注入口刻意保持包内可见 —— 生产装配只有 {@code QuestPlugin} 一条路径，
 * 不该为了测试把存储介质替换能力开成公共 API。这个桥接类只存在于 {@code src/test}，
 * 因此既守住了生产可见性，又让跨包的接缝测试能接入内存实现。
 */
public final class PersistenceSeamAccess {

    private PersistenceSeamAccess() {
    }

    public static QuestDataManager questDataManager(QuestStore store, Logger logger) {
        return new QuestDataManager(store, logger);
    }

    public static BoardManager boardManager(BoardStore store, Logger logger) {
        return new BoardManager(store, logger);
    }

    public static ViolationManager violationManager(ViolationStore store, Logger logger) {
        return new ViolationManager(store, logger);
    }

    public static WarehouseManager warehouseManager(WarehouseStore store, Logger logger) {
        return new WarehouseManager(store, logger);
    }
}
