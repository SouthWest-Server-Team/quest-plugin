package com.xinantown.quest.persistence;

import org.bukkit.inventory.ItemStack;

import java.util.Map;
import java.util.UUID;

/**
 * 委托共享仓库的持久化接缝。
 *
 * <p>{@link ItemStack} 是 Bukkit 类型，但这里它就是领域模型本身 —— 仓库里存的东西就是物品。
 * 改成字节数组会把「序列化格式」泄漏成存储契约，也会让调用方无法直接使用读出的内容。
 *
 * <h2>换 SQLite 时这个接口要怎么重构</h2>
 *
 * <p>按委托 id 分片的<b>整快照</b>读写：一次 {@link #save} 就是该委托仓库的全部槽位，
 * 无法表达「只改第 3 格」。迁移到 SQLite 时应改成按 (quest_id, slot) 主键的行操作：
 * {@code warehouse_items(quest_id, slot, item_blob)} 上的 {@code upsertSlot(...)} /
 * {@code deleteSlot(...)} / {@code findByQuest(...)}；整快照覆盖只保留给导入入口。
 * 另外 {@code item_blob} 该怎么编码（服务端序列化字节 / 物品快照文本）属于实现细节，
 * 不要变成接口参数类型 —— 接口继续只认 {@link ItemStack}。
 */
public interface WarehouseStore {

    /** 读取某条委托的仓库内容（槽位 → 物品）；没有存档时返回空表，不返回 {@code null}。 */
    Map<Integer, ItemStack> load(UUID questId);

    /**
     * 以给定内容整体覆盖某条委托的仓库。
     *
     * <p><b>整快照覆盖</b>（按委托分片）：无法只改单个槽位；SQLite 下的重构方向见类注释。
     *
     * <p><b>失败语义</b>：实现<b>不得</b>向调用方抛异常 —— 写失败须记日志并放弃本次写入。
     * 调用方（{@code WarehouseManager.save}）只做转交、没有回滚逻辑；现有
     * {@code Yaml*Store} 即吞掉 IO 异常 + 记 severe 日志 + 正常返回。
     */
    void save(UUID questId, Map<Integer, ItemStack> items);

    /**
     * 删除某条委托的仓库；不存在时静默返回。
     *
     * <p><b>失败语义</b>：与 {@link #save} 一致 —— 不向调用方抛异常，失败只记日志；
     * 调用方会认为仓库已经清空。
     */
    void delete(UUID questId);
}
