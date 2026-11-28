package com.xinantown.quest.persistence;

import org.bukkit.inventory.ItemStack;

import java.util.Map;
import java.util.UUID;

/**
 * 委托共享仓库的持久化接缝。
 *
 * <p>{@link ItemStack} 是 Bukkit 类型，但这里它就是领域模型本身 —— 仓库里存的东西就是物品。
 * 改成字节数组会把「序列化格式」泄漏成存储契约，也会让调用方无法直接使用读出的内容。
 */
public interface WarehouseStore {

    /** 读取某条委托的仓库内容（槽位 → 物品）；没有存档时返回空表，不返回 {@code null}。 */
    Map<Integer, ItemStack> load(UUID questId);

    /** 以给定内容整体覆盖某条委托的仓库。 */
    void save(UUID questId, Map<Integer, ItemStack> items);

    /** 删除某条委托的仓库；不存在时静默返回。 */
    void delete(UUID questId);
}
