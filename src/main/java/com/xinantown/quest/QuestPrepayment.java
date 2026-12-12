package com.xinantown.quest;

import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.entity.Player;

/** A balance check is not proof of prepayment. Only the provider can confirm the withdrawal. */
final class QuestPrepayment {
    private QuestPrepayment() {}

    // Vault 1.7 transactionSuccess() switches on type, which may be missing in an incomplete receipt.
    static boolean isSuccess(EconomyResponse receipt) {
        return receipt != null && receipt.type == EconomyResponse.ResponseType.SUCCESS;
    }

    static boolean confirmed(Player player, EconomyResponse receipt) {
        if (isSuccess(receipt)) return true;
        player.sendMessage("§c预扣款未获确认，委托未变更。请先核对扣款记录。");
        return false;
    }
}
