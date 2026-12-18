package com.xinantown.quest;

import com.xinantown.quest.model.Quest;
import com.xinantown.quest.model.QuestStatus;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public class QuestScheduler implements Runnable {

    private final QuestPlugin plugin;
    private final QuestDataManager dataManager;
    private BukkitTask task;

    public QuestScheduler(QuestPlugin plugin) {
        this.plugin = plugin;
        this.dataManager = plugin.getDataManager();
    }

    public void start() {
        task = Bukkit.getScheduler().runTaskTimer(plugin, this, 600L, 600L); // 30s
    }

    public void stop() { if (task != null) task.cancel(); }

    @Override
    public void run() {
        List<Quest> all = new ArrayList<>(dataManager.loadAll());
        List<Runnable> receiptWarnings = new ArrayList<>();
        boolean changed = false;

        for (int i = 0; i < all.size(); i++) {
            Quest q = all.get(i);
            if (q.isExpired()) {
                Quest expired = q.cancel();
                all.set(i, expired);
                changed = true;

                // Notify parties
                notify(q.publisherId(), "§c[委托] §6" + q.title() + " §c已过期取消。");
                if (q.acceptorId() != null) {
                    notify(q.acceptorId(), "§c[委托] §6" + q.title() + " §c已过期取消。");
                    // Remove scroll from online acceptor
                    Player acc = Bukkit.getPlayer(q.acceptorId());
                    if (acc != null) QuestScroll.removeFromInventory(acc, q.id(), plugin);
                }

                // Apply penalty
                if (q.status() == QuestStatus.OPEN) {
                    // Return deposit
                    var econ = Bukkit.getServicesManager().getRegistration(net.milkbowl.vault.economy.Economy.class);
                    EconomyResponse refund = econ == null ? null
                            : econ.getProvider().depositPlayer(Bukkit.getOfflinePlayer(q.publisherId()), SettlementRules.publisherRefundOnExpireBeforeAccepted(q.deposit(), q.reward()));
                    warnIfUnconfirmed(receiptWarnings, q.publisherId(), q.title(), "押金和报酬退还", refund);
                }
                if (q.status() == QuestStatus.ACCEPTED && q.acceptorId() != null) {
                    // Register violation for acceptor（经交互层取城邦，不直连 Towny 内部类）
                    String townName = acceptorTownName(q);
                    if (townName != null) plugin.getViolationManager().addViolation(townName);

                    var econ = Bukkit.getServicesManager().getRegistration(net.milkbowl.vault.economy.Economy.class);
                    EconomyResponse debit = null;
                    EconomyResponse credit = null;
                    EconomyResponse refund = null;
                    if (econ != null) {
                        double penalty = SettlementRules.acceptorExpirePenalty(q.reward(), plugin.getConfig().getDouble("cancel-penalty-acceptor", 3.0));
                        debit = econ.getProvider().withdrawPlayer(Bukkit.getOfflinePlayer(q.acceptorId()), penalty);
                        credit = econ.getProvider().depositPlayer(Bukkit.getOfflinePlayer(q.publisherId()), SettlementRules.publisherReceiptsOnExpireAccepted(penalty, q.deposit(), q.reward()));
                        refund = econ.getProvider().depositPlayer(Bukkit.getOfflinePlayer(q.acceptorId()), SettlementRules.acceptorRefundOnExpireAccepted(q.deposit()));
                    }
                    warnIfUnconfirmed(receiptWarnings, q.acceptorId(), q.title(), "超时罚款扣除", debit);
                    warnIfUnconfirmed(receiptWarnings, q.publisherId(), q.title(), "罚款、押金和报酬合计入账", credit);
                    warnIfUnconfirmed(receiptWarnings, q.acceptorId(), q.title(), "押金返还", refund);
                }
            }
        }

        if (changed) dataManager.saveAll(all);

        // Update scroll lore for online players
        updateScrollLore(all);
        // 新提示放到原有处理之后，避免发送消息影响本轮结算与保存。
        receiptWarnings.forEach(Runnable::run);
    }

    private void warnIfUnconfirmed(List<Runnable> warnings, UUID recipient, String title, String action,
                                   EconomyResponse receipt) {
        if (!QuestPrepayment.isSuccess(receipt)) {
            warnings.add(() -> notify(recipient, "§e[委托] §6" + title + " §e" + action + "未取得成功回执，请核对流水。"));
        }
    }

    private void updateScrollLore(List<Quest> all) {
        QuestScroll scroll = new QuestScroll(plugin);
        for (Player player : Bukkit.getOnlinePlayers()) {
            for (int i = 0; i < player.getInventory().getSize(); i++) {
                var item = player.getInventory().getItem(i);
                if (!scroll.isScroll(item)) continue;
                UUID qid = scroll.getQuestId(item);
                if (qid == null) continue;
                all.stream().filter(q -> q.id().equals(qid)).findFirst()
                        .ifPresent(q -> scroll.updateLore(item, q));
            }
        }
    }

    private void notify(java.util.UUID uuid, String msg) {
        Player p = Bukkit.getPlayer(uuid);
        if (p != null) p.sendMessage(msg);
    }

    /**
     * 违约记账用的城邦名（语义与改造前一致：接取方所属城邦）。
     *
     * <p>优先经交互层查接取方此刻的城邦；查不到（玩家离线、交互层不可用）但这条城邦委托有归属城邦时，
     * 退回用委托自己的归属城邦名 —— 改造前 {@code TownyAPI.getTown(UUID)} 对离线玩家也能解析，
     * 这样离线接取方的违约不会被漏记。
     */
    private String acceptorTownName(Quest q) {
        var view = com.xinantown.quest.town.TownQueryBridge.viewOf(plugin.getTownQueryBridge(), q.acceptorId());
        if (view.hasTown()) return view.townName();
        if (q.isTownQuest() && q.townName() != null && !q.townName().isBlank()) return q.townName();
        return null;
    }
}
