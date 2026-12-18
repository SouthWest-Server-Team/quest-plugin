package com.xinantown.quest;

import com.xinantown.quest.model.Quest;
import com.xinantown.quest.model.QuestStatus;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import java.util.*;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.event.player.PlayerJoinEvent;

import java.util.*;
import java.util.stream.Collectors;

public class QuestGuiManager implements Listener {

    private final QuestPlugin plugin;
    private final QuestDataManager dataManager;
    private final Map<UUID, Quest> openGuis = new HashMap<>();
    private final Map<UUID, Boolean> approveConfirm = new HashMap<>(); // confirm state
    private final Map<UUID, Quest> pendingReject = new java.util.concurrent.ConcurrentHashMap<>(); // async chat lookup only
    private Economy econ;

    public QuestGuiManager(QuestPlugin plugin) {
        this.plugin = plugin;
        this.dataManager = plugin.getDataManager();
        RegisteredServiceProvider<Economy> rsp = Bukkit.getServicesManager().getRegistration(Economy.class);
        if (rsp != null) econ = rsp.getProvider();
    }

    public void openWarehouse(Player player, Quest quest) {
        UUID questId = quest.id();
        quest = dataManager.loadAll().stream().filter(q -> q.id().equals(questId)).findFirst().orElse(null);
        if (quest == null) {
            player.sendMessage("§7该委托已不存在。");
            return;
        }
        // Guard: completed or cancelled quests have no warehouse
        if (quest.status() == QuestStatus.COMPLETED || quest.status() == QuestStatus.CANCELLED) {
            player.sendMessage("§7该委托已结束，仓库已关闭。");
            return;
        }
        // Guard: acceptor cannot open warehouse after submitting
        boolean isAcceptor = quest.acceptorId() != null && quest.acceptorId().equals(player.getUniqueId());
        if (isAcceptor && quest.status() == QuestStatus.SUBMITTED) {
            player.sendMessage("§7委托已提交，仓库已锁定，等待发布方确认。");
            return;
        }
        int size = 54;
        Inventory inv = Bukkit.createInventory(null, size, "§8委托仓库 - " + truncate(quest.title(), 20));

        // Load saved warehouse items
        Map<Integer, ItemStack> saved = plugin.getWarehouseManager().load(quest.id());
        for (var e : saved.entrySet()) {
            if (e.getKey() < size - 9) inv.setItem(e.getKey(), e.getValue());
        }

        // Add buttons on last row
        boolean isPublisher = quest.publisherId().equals(player.getUniqueId());
        boolean isSubmitted = quest.status() == QuestStatus.SUBMITTED;

        if (isAcceptor && quest.status() == QuestStatus.ACCEPTED) {
            inv.setItem(size - 5, createButton(Material.LIME_STAINED_GLASS_PANE, "§a提交委托"));
            inv.setItem(size - 4, createButton(Material.YELLOW_STAINED_GLASS_PANE, "§e暂存"));
            inv.setItem(size - 3, createButton(Material.RED_STAINED_GLASS_PANE, "§c取消委托"));
        }
        if (isAcceptor && isSubmitted) {
            inv.setItem(size - 5, createButton(Material.GRAY_STAINED_GLASS_PANE, "§7已提交，等待确认"));
        }
        if (isPublisher && quest.status() == QuestStatus.SUBMITTED) {
            inv.setItem(size - 6, createButton(Material.GREEN_STAINED_GLASS_PANE, "§a同意"));
            inv.setItem(size - 5, createButton(Material.RED_STAINED_GLASS_PANE, "§c驳回 (" + quest.rejectCount() + "/" + plugin.getConfig().getInt("max-rejects", 5) + ")"));
            if (quest.rejectCount() >= plugin.getConfig().getInt("max-rejects", 5) - 1) {
                inv.setItem(size - 4, createButton(Material.BARRIER, "§4终止委托"));
            }
        }
        if (isPublisher) {
            inv.setItem(size - 1, createButton(Material.BARRIER, "§c取消委托"));
        }

        openGuis.put(player.getUniqueId(), quest);
        player.openInventory(inv);
    }

    /**
     * 玩家加入时清理已完成的委托卷（处理离线时未销毁的情况）。
     */
    public void cleanupScrollsOnJoin(Player player) {
        var all = dataManager.loadAll();
        for (Quest q : all) {
            if (q.status() == QuestStatus.COMPLETED || q.status() == QuestStatus.CANCELLED) {
                if (q.acceptorId() != null && q.acceptorId().equals(player.getUniqueId())) {
                    QuestScroll.removeFromInventory(player, q.id(), plugin);
                }
                if (q.publisherId().equals(player.getUniqueId())) {
                    QuestScroll.removeFromInventory(player, q.id(), plugin);
                }
            }
        }
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        cleanupScrollsOnJoin(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Quest quest = openGuis.get(player.getUniqueId());
        if (quest == null) return;
        if (!event.getView().getTitle().contains("委托仓库")) return;
        if (!isCurrent(quest)) {
            event.setCancelled(true);
            closeStaleView(player);
            return;
        }
        // Guard: completed/cancelled quests have no interactive warehouse
        if (quest.status() == QuestStatus.COMPLETED || quest.status() == QuestStatus.CANCELLED) {
            event.setCancelled(true);
            openGuis.remove(player.getUniqueId());
            player.closeInventory();
            return;
        }
        if (!event.getView().getTitle().contains("委托仓库")) return;

        int slot = event.getSlot();
        int size = event.getInventory().getSize();
        boolean isAcceptor = quest.acceptorId() != null && quest.acceptorId().equals(player.getUniqueId());
        boolean isPublisher = quest.publisherId().equals(player.getUniqueId());

        // Button clicks (top inventory only — player inventory items with colored names must not match)
        if (event.getClickedInventory() != null && event.getClickedInventory().equals(event.getView().getTopInventory())) {
            String btn = getButtonLabel(event.getCurrentItem());
            if (btn != null) {
                event.setCancelled(true);
                if (btn.equals("§a提交委托") && isAcceptor && quest.status() == QuestStatus.ACCEPTED) handleSubmit(player, quest, event.getInventory(), size);
                else if (btn.equals("§e暂存") && isAcceptor && quest.status() == QuestStatus.ACCEPTED) handleSave(player, quest, event.getInventory(), size);
                else if (btn.equals("§a同意") && isPublisher && quest.status() == QuestStatus.SUBMITTED) {
                    if (approveConfirm.getOrDefault(player.getUniqueId(), false)) {
                        approveConfirm.remove(player.getUniqueId());
                        handleApprove(player, quest);
                    } else {
                        approveConfirm.put(player.getUniqueId(), true);
                        event.getInventory().setItem(slot, createButton(Material.GREEN_STAINED_GLASS_PANE, "§a确认同意"));
                        int revertSlot = slot + 1;
                        if (revertSlot < size) {
                            event.getInventory().setItem(revertSlot, createButton(Material.GRAY_STAINED_GLASS_PANE, "§7返回"));
                        }
                    }
                }
                else if (btn.equals("§a确认同意") && isPublisher && quest.status() == QuestStatus.SUBMITTED) {
                    approveConfirm.remove(player.getUniqueId());
                    handleApprove(player, quest);
                }
                else if (btn.equals("§7返回") && isPublisher) {
                    approveConfirm.remove(player.getUniqueId());
                    player.closeInventory();
                }
                else if (btn.startsWith("§c驳回") && isPublisher && quest.status() == QuestStatus.SUBMITTED) handleReject(player, quest);
                else if (btn.equals("§4终止委托") && isPublisher && quest.status() == QuestStatus.SUBMITTED
                        && quest.rejectCount() >= plugin.getConfig().getInt("max-rejects", 5) - 1) handleTerminate(player, quest);
                else if (btn.equals("§c取消委托") && (isPublisher || isAcceptor)) handleCancel(player, quest);
                return;
            }
        }

        // Acceptor can modify inventory; publisher is read-only
        if (!isAcceptor) { event.setCancelled(true); return; }
        // Submitted: lock warehouse for acceptor too
        if (quest.status() == QuestStatus.SUBMITTED) { event.setCancelled(true); return; }
        // Allow clicks in main area only (not button row)
        if (slot >= size - 9 && slot < size) { event.setCancelled(true); return; }
        // Shift-click from player inventory into warehouse: reject if main area (0..size-9) has no space
        if (event.isShiftClick() && event.getClickedInventory() != null
                && event.getClickedInventory().equals(event.getView().getBottomInventory())) {
            ItemStack moved = event.getCurrentItem();
            Inventory top = event.getView().getTopInventory();
            boolean canFit = false;
            if (moved != null && moved.getType() != Material.AIR) {
                for (int i = 0; i < top.getSize() - 9; i++) {
                    ItemStack existing = top.getItem(i);
                    if (existing == null || existing.getType() == Material.AIR) {
                        canFit = true;
                        break;
                    }
                    if (existing.isSimilar(moved) && existing.getAmount() < existing.getMaxStackSize()) {
                        canFit = true;
                        break;
                    }
                }
            }
            if (!canFit) {
                event.setCancelled(true);
                return;
            }
        }
        // Click allowed — un-cancel in case other plugins (Slimefun) cancelled it
        event.setCancelled(false);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onInventoryDrag(InventoryDragEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        Quest quest = openGuis.get(player.getUniqueId());
        if (quest == null) return;
        if (!event.getView().getTitle().contains("委托仓库")) return;
        if (!isCurrent(quest)) {
            event.setCancelled(true);
            closeStaleView(player);
            return;
        }
        // Guard: completed/cancelled quests have no interactive warehouse
        if (quest.status() == QuestStatus.COMPLETED || quest.status() == QuestStatus.CANCELLED) {
            event.setCancelled(true);
            openGuis.remove(player.getUniqueId());
            player.closeInventory();
            return;
        }
        if (!event.getView().getTitle().contains("委托仓库")) return;

        int size = event.getInventory().getSize();
        boolean isAcceptor = quest.acceptorId() != null && quest.acceptorId().equals(player.getUniqueId());

        // Non-acceptor is read-only
        if (!isAcceptor) { event.setCancelled(true); return; }
        // Submitted: lock warehouse for acceptor too
        if (quest.status() == QuestStatus.SUBMITTED) { event.setCancelled(true); return; }
        // If the drag touches the button row, cancel it entirely
        for (int rawSlot : event.getRawSlots()) {
            if (rawSlot >= size - 9 && rawSlot < size) {
                event.setCancelled(true);
                return;
            }
        }
        // Drags in the main area or player inventory are allowed
        event.setCancelled(false);
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent event) {
        if (!(event.getPlayer() instanceof Player player)) return;
        Quest quest = openGuis.remove(player.getUniqueId());
        if (quest == null) return;
        approveConfirm.remove(player.getUniqueId());
        if (!isCurrent(quest)) return;
        // Only the acceptor's open warehouse is auto-saved on close; publisher is read-only
        boolean isAcceptor = quest.acceptorId() != null && quest.acceptorId().equals(player.getUniqueId());
        if (!isAcceptor) return;
        if (quest.status() == QuestStatus.COMPLETED || quest.status() == QuestStatus.CANCELLED) return;
        // Auto-save on close
        Map<Integer, ItemStack> items = new HashMap<>();
        for (int i = 0; i < event.getInventory().getSize() - 9; i++) {
            ItemStack item = event.getInventory().getItem(i);
            if (item != null && item.getType() != Material.AIR) {
                items.put(i, item);
            }
        }
        plugin.getWarehouseManager().save(quest.id(), items);
    }

    private void handleSubmit(Player player, Quest quest, Inventory inv, int size) {
        Map<Integer, ItemStack> items = new HashMap<>();
        for (int i = 0; i < size - 9; i++) {
            ItemStack item = inv.getItem(i);
            if (item != null && item.getType() != Material.AIR) items.put(i, item);
        }
        plugin.getWarehouseManager().save(quest.id(), items);
        updateQuest(player, quest.submit());
        player.closeInventory();
        player.sendMessage("§a委托已提交，等待发布者确认！");
        Player pub = Bukkit.getPlayer(quest.publisherId());
        if (pub != null) {
            String shortId = quest.id().toString().substring(0, 8);
            pub.sendMessage("§a[委托] §6" + quest.title() + " §a已提交，");
            TextComponent click = new TextComponent("§6§l[点击这里打开仓库]");
            click.setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/quest warehouse " + shortId));
            click.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                    new ComponentBuilder("§7打开 " + quest.title() + " 的仓库").create()));
            pub.spigot().sendMessage(click);
        }
    }

    private void handleSave(Player player, Quest quest, Inventory inv, int size) {
        Map<Integer, ItemStack> items = new HashMap<>();
        for (int i = 0; i < size - 9; i++) {
            ItemStack item = inv.getItem(i);
            if (item != null && item.getType() != Material.AIR) items.put(i, item);
        }
        plugin.getWarehouseManager().save(quest.id(), items);
        player.sendMessage("§e仓库已暂存。");
    }

    private void handleApprove(Player player, Quest quest) {
        // 需求3: 先移除接收方的委托卷
        Player acceptor = quest.acceptorId() != null ? Bukkit.getPlayer(quest.acceptorId()) : null;
        if (acceptor != null && acceptor.isOnline()) {
            QuestScroll.removeFromInventory(acceptor, quest.id(), plugin);
        }

        // Transfer warehouse items to publisher
        Map<Integer, ItemStack> items = plugin.getWarehouseManager().load(quest.id());
        String delivery = "本次未向背包发放物品。";
        if (!items.isEmpty() && player.isOnline()) {
            boolean hadOverflow = false;
            for (ItemStack item : items.values()) {
                Map<Integer, ItemStack> leftover = player.getInventory().addItem(item);
                for (ItemStack overflow : leftover.values()) {
                    hadOverflow = true;
                    player.getWorld().dropItemNaturally(player.getLocation(), overflow);
                }
            }
            plugin.getWarehouseManager().delete(quest.id());
            delivery = hadOverflow ? "背包未全部收下，请核对脚下的剩余物品。" : "本次发放的物品已放入背包。";
        }

        EconomyResponse refund = null;
        EconomyResponse payout = null;
        if (econ != null) {
            refund = econ.depositPlayer(player, SettlementRules.publisherRefundOnComplete(quest.deposit()));
            payout = econ.depositPlayer(Bukkit.getOfflinePlayer(quest.acceptorId()), SettlementRules.acceptorPayoutOnComplete(quest.deposit(), quest.reward()));
        }
        updateQuest(player, quest.complete());
        Bukkit.getPluginManager().callEvent(new com.xinantown.quest.event.QuestCompletedEvent(quest));
        QuestScroll.removeFromInventory(player, quest.id(), plugin);
        player.closeInventory();
        player.sendMessage("§a你已同意这项委托。" + delivery + " 押金返还：" + receiptMessage(refund));
        if (acceptor != null) acceptor.sendMessage("§a[委托] §6" + quest.title()
                + " §a发布方已同意。报酬和押金发放：" + receiptMessage(payout));
    }

    private static String receiptMessage(EconomyResponse receipt) {
        return QuestPrepayment.isSuccess(receipt)
                ? "经济服务返回成功。" : "§e未取得成功回执，请核对流水。";
    }

    private void handleReject(Player player, Quest quest) {
        pendingReject.put(player.getUniqueId(), quest);
        player.closeInventory();
        player.sendMessage("§e请在聊天栏输入驳回理由（30秒内有效）：");
    }

    private void executeReject(Player player, Quest quest, String reason) {
        if (!isCurrent(quest) || quest.status() != QuestStatus.SUBMITTED
                || !quest.publisherId().equals(player.getUniqueId())) {
            player.sendMessage("§7委托状态已变化，请重新打开仓库。");
            return;
        }
        int max = plugin.getConfig().getInt("max-rejects", 5);
        updateQuest(player, quest.reject(max));

        if (quest.rejectCount() + 1 >= max) {
            player.sendMessage("§c委托已因多次驳回而终止。");
        } else {
            player.sendMessage("§e委托已驳回（第 " + (quest.rejectCount() + 1) + " 次）。");
        }
        Player acc = Bukkit.getPlayer(quest.acceptorId());
        if (acc != null) {
            acc.sendMessage("§c[委托] §6" + quest.title() + " §c第 " + (quest.rejectCount() + 1) + " 次被驳回: §7" + reason);
        }
    }

    @EventHandler
    public void onChat(org.bukkit.event.player.AsyncPlayerChatEvent event) {
        Player player = event.getPlayer();
        Quest quest = pendingReject.get(player.getUniqueId());
        if (quest == null) return;

        event.setCancelled(true);
        String reason = event.getMessage();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (pendingReject.remove(player.getUniqueId(), quest)) executeReject(player, quest, reason);
        });
    }

    public boolean hasPendingInput(Player player) {
        return pendingReject.containsKey(player.getUniqueId());
    }

    private void handleTerminate(Player player, Quest quest) {
        EconomyResponse publisherRefund = null;
        EconomyResponse acceptorRefund = null;
        if (econ != null) {
            publisherRefund = econ.depositPlayer(player, SettlementRules.publisherRefundOnTerminate(quest.deposit()));
            acceptorRefund = econ.depositPlayer(Bukkit.getOfflinePlayer(quest.acceptorId()), SettlementRules.acceptorRefundOnTerminate(quest.deposit()));
        }
        updateQuest(player, quest.cancel());
        Bukkit.getPluginManager().callEvent(new com.xinantown.quest.event.QuestCompletedEvent(quest));
        // 移除双方委托卷
        Player acceptor = quest.acceptorId() != null ? Bukkit.getPlayer(quest.acceptorId()) : null;
        if (acceptor != null && acceptor.isOnline()) {
            QuestScroll.removeFromInventory(acceptor, quest.id(), plugin);
        }
        QuestScroll.removeFromInventory(player, quest.id(), plugin);
        player.closeInventory();
        player.sendMessage("§e终止操作。你的押金返还：" + receiptMessage(publisherRefund)
                + " 接取方押金返还：" + receiptMessage(acceptorRefund));
    }

    private void handleCancel(Player player, Quest quest) {
        String message;
        if (quest.status() == QuestStatus.ACCEPTED) {
            boolean isPublisher = quest.publisherId().equals(player.getUniqueId());
            String fee = "罚款";
            EconomyResponse debit = null;
            EconomyResponse compensation = null;
            EconomyResponse refund = null;
            if (econ != null) {
                double penalty = isPublisher
                        ? SettlementRules.publisherCancelPenalty(quest.reward(), plugin.getConfig().getDouble("cancel-penalty-publisher", 0.5))
                        : SettlementRules.acceptorCancelPenalty(quest.reward(), plugin.getConfig().getDouble("cancel-penalty-acceptor", 3.0));
                fee += " $" + (penalty == Math.rint(penalty) ? String.format("%.0f", penalty) : Double.toString(penalty));
                if (!econ.has(player, penalty)) {
                    player.sendMessage("§c余额不足，无法支付取消" + fee);
                    return;
                }
                debit = econ.withdrawPlayer(player, penalty);
                compensation = econ.depositPlayer(Bukkit.getOfflinePlayer(isPublisher ? quest.acceptorId() : quest.publisherId()), penalty);
                refund = econ.depositPlayer(player, SettlementRules.cancellerRefund(quest.deposit()));
            }
            message = "§e取消操作。" + fee + "扣除：" + receiptMessage(debit)
                    + " 对方收取罚款：" + receiptMessage(compensation) + " 你的押金返还：" + receiptMessage(refund);
        } else {
            EconomyResponse refund = econ == null ? null
                    : econ.depositPlayer(player, SettlementRules.publisherRefundOnWithdraw(quest.deposit()));
            message = (quest.status() == QuestStatus.OPEN ? "§e撤回操作。" : "§e取消操作。")
                    + "你的押金返还：" + receiptMessage(refund);
        }
        player.sendMessage(message);
        updateQuest(player, quest.cancel());
        Bukkit.getPluginManager().callEvent(new com.xinantown.quest.event.QuestCompletedEvent(quest));
        // 移除双方委托卷
        Player acceptor = quest.acceptorId() != null ? Bukkit.getPlayer(quest.acceptorId()) : null;
        if (acceptor != null && acceptor.isOnline()) {
            QuestScroll.removeFromInventory(acceptor, quest.id(), plugin);
        }
        QuestScroll.removeFromInventory(player, quest.id(), plugin);
        player.closeInventory();
    }

    private void updateQuest(Player player, Quest updated) {
        synchronized (dataManager) {
            List<Quest> all = new ArrayList<>(dataManager.loadAll());
            boolean found = false;
            for (int i = 0; i < all.size(); i++) {
                Quest current = all.get(i);
                if (!current.id().equals(updated.id())) continue;
                if (current.status() == QuestStatus.CANCELLED || current.status() == QuestStatus.COMPLETED) return;
                all.set(i, updated);
                found = true;
                break;
            }
            if (!found) return;
            dataManager.saveAll(all);
        }
        openGuis.computeIfPresent(player.getUniqueId(), (id, shown) -> shown.id().equals(updated.id()) ? updated : shown);
    }

    private boolean isCurrent(Quest shown) {
        return dataManager.loadAll().stream().anyMatch(shown::equals);
    }

    private void closeStaleView(Player player) {
        openGuis.remove(player.getUniqueId());
        approveConfirm.remove(player.getUniqueId());
        player.closeInventory();
        player.sendMessage("§7委托状态已变化，请重新打开仓库。");
    }

    private ItemStack createButton(Material mat, String name) {
        ItemStack item = new ItemStack(mat);
        ItemMeta meta = item.getItemMeta();
        meta.setDisplayName(name);
        item.setItemMeta(meta);
        return item;
    }

    private String getButtonLabel(ItemStack item) {
        if (item == null || !item.hasItemMeta() || !item.getItemMeta().hasDisplayName()) return null;
        String name = item.getItemMeta().getDisplayName();
        return name.startsWith("§") ? name : null;
    }

    private String truncate(String s, int max) {
        return s.length() > max ? s.substring(0, max) : s;
    }
}
