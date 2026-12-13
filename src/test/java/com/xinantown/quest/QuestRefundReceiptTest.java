package com.xinantown.quest;

import com.xinantown.quest.model.QuestStatus;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class QuestRefundReceiptTest {
    @TempDir Path dir;

    @ParameterizedTest
    @CsvSource({"OPEN,success", "OPEN,failure", "OPEN,missing", "OPEN,untyped", "OPEN,absent", "SUBMITTED,missing"})
    void singleRefundUsesOnlyTheExistingPublisherDeposit(QuestStatus status, String receipt) {
        try (var h = new SettlementHarness(dir)) {
            var pub = h.player("发布方");
            h.publish(pub, 500, 100);
            if (status == QuestStatus.SUBMITTED) {
                var acc = h.player("接取方");
                h.acceptViaBoard(acc, h.quest());
                assertTrue(h.submitViaGui(acc, h.quest()));
            }
            assertEquals(status, h.quest().status());
            clearInvocations(h.economy());
            if (receipt.equals("absent")) h.setEconomyAvailable(false);
            else doReturn(result(receipt)).when(h.economy()).depositPlayer(any(OfflinePlayer.class), anyDouble());
            h.openWarehouse(pub, h.quest());
            assertTrue(h.clickButton(pub, "§c取消委托"));
            assertEquals(QuestStatus.CANCELLED, h.quest().status());
            verify(pub).sendMessage(contains((status == QuestStatus.OPEN ? "撤回操作。" : "取消操作。")
                    + "你的押金返还：" + expected(receipt)));
            if (!receipt.equals("absent")) verify(h.economy()).depositPlayer(pub, 100d);
            verifyNoMoreInteractions(h.economy());
        }
    }

    @ParameterizedTest
    @CsvSource({"success,failure", "failure,success", "missing,missing", "success,untyped", "absent,absent"})
    void thresholdTerminationReportsEachRefund(String ownerRefund, String acceptorRefund) {
        try (var h = new SettlementHarness(dir)) {
            var pub = h.player("发布方");
            var acc = h.player("接取方");
            h.publish(pub, 500, 100);
            h.acceptViaBoard(acc, h.quest());
            assertTrue(h.submitViaGui(acc, h.quest()));
            h.withRejectCount(h.quest(), 4);
            clearInvocations(h.economy());
            if (ownerRefund.equals("absent")) h.setEconomyAvailable(false);
            else doReturn(result(ownerRefund), result(acceptorRefund)).when(h.economy())
                    .depositPlayer(any(OfflinePlayer.class), anyDouble());
            h.openWarehouse(pub, h.quest());
            assertTrue(h.clickButton(pub, "§4终止委托"));
            assertEquals(QuestStatus.CANCELLED, h.quest().status());
            verify(pub).sendMessage(contains("你的押金返还：" + expected(ownerRefund)));
            verify(pub).sendMessage(contains("接取方押金返还：" + expected(acceptorRefund)));
            if (!ownerRefund.equals("absent")) {
                var order = inOrder(h.economy());
                order.verify(h.economy()).depositPlayer(pub, 100d);
                order.verify(h.economy()).depositPlayer(argThat((OfflinePlayer p) -> acc.getUniqueId().equals(p.getUniqueId())), eq(100d));
            }
            verifyNoMoreInteractions(h.economy());
        }
    }

    @ParameterizedTest
    @CsvSource({"true,success,failure,success", "false,failure,success,missing",
                "true,missing,success,failure", "false,untyped,success,untyped", "false,absent,absent,absent"})
    void acceptedCancellationSeparatesFeeDebitCompensationAndRefund(boolean ownerCancels, String debit,
                                                                   String compensation, String refund) {
        try (var h = new SettlementHarness(dir)) {
            var pub = h.player("发布方");
            var acc = h.player("接取方");
            h.publish(pub, 500, 100);
            h.acceptViaBoard(acc, h.quest());
            var actor = ownerCancels ? pub : acc;
            var other = ownerCancels ? acc : pub;
            double penalty = ownerCancels ? 250d : 1500d;
            clearInvocations(h.economy());
            if (debit.equals("absent")) h.setEconomyAvailable(false);
            else {
                doReturn(result(debit)).when(h.economy()).withdrawPlayer(any(OfflinePlayer.class), anyDouble());
                doReturn(result(compensation), result(refund)).when(h.economy()).depositPlayer(any(OfflinePlayer.class), anyDouble());
            }
            h.openWarehouse(actor, h.quest());
            assertTrue(h.clickButton(actor, "§c取消委托"));
            assertEquals(QuestStatus.CANCELLED, h.quest().status());
            verify(actor).sendMessage(contains("扣除：" + expected(debit)));
            verify(actor).sendMessage(contains("对方收取罚款：" + expected(compensation)));
            verify(actor).sendMessage(contains("你的押金返还：" + expected(refund)));
            if (!debit.equals("absent")) {
                var order = inOrder(h.economy());
                order.verify(h.economy()).has(actor, penalty);
                order.verify(h.economy()).withdrawPlayer(actor, penalty);
                order.verify(h.economy()).depositPlayer(argThat((OfflinePlayer p) -> other.getUniqueId().equals(p.getUniqueId())), eq(penalty));
                order.verify(h.economy()).depositPlayer(actor, 100d);
            }
            verifyNoMoreInteractions(h.economy());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void insufficientFundsKeepTheCancellationUnchanged(boolean ownerCancels) {
        try (var h = new SettlementHarness(dir)) {
            var pub = h.player("发布方");
            var acc = h.player("接取方");
            h.publish(pub, 500, 100);
            h.acceptViaBoard(acc, h.quest());
            var actor = ownerCancels ? pub : acc;
            h.setCanAfford(false);
            clearInvocations(h.economy());
            h.openWarehouse(actor, h.quest());
            assertTrue(h.clickButton(actor, "§c取消委托"));
            assertEquals(QuestStatus.ACCEPTED, h.quest().status());
            verify(actor).sendMessage(contains("余额不足"));
            verify(h.economy()).has(actor, ownerCancels ? 250d : 1500d);
            verifyNoMoreInteractions(h.economy());
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void cancellationShowsTheSameFractionalPenaltyAsTheVaultRequest(boolean affordable) {
        try (var h = new SettlementHarness(dir)) {
            var pub = h.player("发布方");
            var acc = h.player("接取方");
            h.publish(pub, 101, 100);
            h.acceptViaBoard(acc, h.quest());
            h.setCanAfford(affordable);
            clearInvocations(h.economy());
            h.openWarehouse(pub, h.quest());
            assertTrue(h.clickButton(pub, "§c取消委托"));

            verify(h.economy()).has(pub, 50.5d);
            if (affordable) {
                verify(h.economy()).withdrawPlayer(pub, 50.5d);
                verify(pub).sendMessage(contains("罚款 $50.5扣除：经济服务返回成功"));
                assertEquals(QuestStatus.CANCELLED, h.quest().status());
            } else {
                verify(pub).sendMessage("§c余额不足，无法支付取消罚款 $50.5");
                verifyNoMoreInteractions(h.economy());
                assertEquals(QuestStatus.ACCEPTED, h.quest().status());
            }
        }
    }

    @Test
    void ordinaryCancellationKeepsItsReceiptBeforeTheStateChange() {
        try (var h = new SettlementHarness(dir)) {
            var pub = h.player("发布方");
            h.publish(pub, 500, 100);
            List<QuestStatus> statusesAtReceipt = new ArrayList<>();
            doAnswer(invocation -> {
                verify(h.economy()).depositPlayer(pub, 100d);
                statusesAtReceipt.add(h.quest().status());
                return null;
            }).when(pub).sendMessage(contains("押金"));
            h.openWarehouse(pub, h.quest());
            assertTrue(h.clickButton(pub, "§c取消委托"));
            assertEquals(List.of(QuestStatus.OPEN), statusesAtReceipt);
            assertEquals(QuestStatus.CANCELLED, h.quest().status());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"success", "failure", "unsupported", "untyped", "missing", "absent"})
    void expiredOpenOrderWarnsOnlyForAnUnconfirmedRefund(String receipt) {
        try (var h = new SettlementHarness(dir)) {
            var pub = h.player("发布方");
            var q = h.expireAcceptDeadline(h.publish(pub, 500, 100));
            h.online(pub);
            if (receipt.equals("absent")) h.setEconomyAvailable(false);
            else doReturn(result(receipt)).when(h.economy()).depositPlayer(any(OfflinePlayer.class), anyDouble());
            clearInvocations(h.economy(), pub);
            doAnswer(i -> {
                assertEquals(QuestStatus.CANCELLED, h.quest().status());
                return null;
            }).when(pub).sendMessage(contains("未取得成功回执"));

            h.expireTick();
            h.expireTick();
            assertEquals(q.cancel(), h.quest());
            var order = inOrder(pub, h.economy());
            order.verify(pub).sendMessage(contains("已过期取消"));
            if (!receipt.equals("absent")) {
                order.verify(h.economy()).depositPlayer(argThat((OfflinePlayer p) -> q.publisherId().equals(p.getUniqueId())), eq(600d));
            }
            if (!receipt.equals("success")) order.verify(pub).sendMessage(contains("押金和报酬退还未取得成功回执"));
            verify(pub, times(receipt.equals("success") ? 1 : 2)).sendMessage(anyString());
            verifyNoMoreInteractions(h.economy());
        }
    }

    @ParameterizedTest
    @CsvSource({"success,success,success", "failure,success,success", "success,missing,success",
                "success,success,failure", "missing,failure,missing", "untyped,unsupported,untyped",
                "absent,absent,absent"})
    void expiredAcceptedOrderWarnsOnlyTheAffectedParty(String debit, String credit, String refund) {
        try (var h = new SettlementHarness(dir)) {
            var pub = h.player("发布方");
            var acc = h.player("接取方");
            var q = h.expireCompleteDeadline(h.acceptViaBoard(acc, h.publish(pub, 500, 100)));
            h.online(pub);
            h.online(acc);
            if (debit.equals("absent")) h.setEconomyAvailable(false);
            else {
                doReturn(result(debit)).when(h.economy()).withdrawPlayer(any(OfflinePlayer.class), anyDouble());
                doReturn(result(credit), result(refund)).when(h.economy()).depositPlayer(any(OfflinePlayer.class), anyDouble());
            }
            clearInvocations(h.economy(), pub, acc);

            h.expireTick();
            h.expireTick();
            assertEquals(q.cancel(), h.quest());
            var order = inOrder(pub, acc, h.economy());
            order.verify(pub).sendMessage(contains("已过期取消"));
            order.verify(acc).sendMessage(contains("已过期取消"));
            if (!debit.equals("absent")) {
                order.verify(h.economy()).withdrawPlayer(argThat((OfflinePlayer p) -> q.acceptorId().equals(p.getUniqueId())), eq(1500d));
                order.verify(h.economy()).depositPlayer(argThat((OfflinePlayer p) -> q.publisherId().equals(p.getUniqueId())), eq(2100d));
                order.verify(h.economy()).depositPlayer(argThat((OfflinePlayer p) -> q.acceptorId().equals(p.getUniqueId())), eq(100d));
            }
            verifyNoMoreInteractions(h.economy());
            if (!debit.equals("success")) order.verify(acc).sendMessage(contains("超时罚款扣除未取得成功回执"));
            if (!credit.equals("success")) order.verify(pub).sendMessage(contains("罚款、押金和报酬合计入账未取得成功回执"));
            if (!refund.equals("success")) order.verify(acc).sendMessage(contains("押金返还未取得成功回执"));
            verify(pub, times(credit.equals("success") ? 1 : 2)).sendMessage(anyString());
            verify(acc, times(1 + (debit.equals("success") ? 0 : 1) + (refund.equals("success") ? 0 : 1))).sendMessage(anyString());
        }
    }

    private static EconomyResponse result(String value) {
        if (value.equals("missing")) return null;
        if (value.equals("untyped")) return new EconomyResponse(0, 0, null, "");
        if (value.equals("unsupported")) return new EconomyResponse(0, 0, EconomyResponse.ResponseType.NOT_IMPLEMENTED, "");
        return new EconomyResponse(0, 0, value.equals("success") ? EconomyResponse.ResponseType.SUCCESS
                : EconomyResponse.ResponseType.FAILURE, "");
    }

    private static String expected(String value) {
        return value.equals("success") ? "经济服务返回成功" : "§e未取得成功回执";
    }
}
