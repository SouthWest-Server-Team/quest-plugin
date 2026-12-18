package com.xinantown.quest;

import com.xinantown.quest.model.QuestStatus;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class QuestApprovalReceiptTest {
    @TempDir Path dir;

    @ParameterizedTest
    @CsvSource({"success,failure", "failure,success", "missing,missing", "untyped,success", "absent,absent"})
    void eachPartyHearsOnlyItsOwnCreditReceipt(String refund, String payout) {
        try (var h = new SettlementHarness(dir)) {
            var pub = h.player("发布方");
            var acc = h.player("接取方");
            h.publish(pub, 500, 100);
            h.acceptViaBoard(acc, h.quest());
            assertTrue(h.submitViaGui(acc, h.quest()));
            h.online(acc);
            if (refund.equals("absent")) {
                h.setEconomyAvailable(false);
            } else {
                doReturn(response(refund), response(payout)).when(h.economy())
                        .depositPlayer(any(OfflinePlayer.class), anyDouble());
            }

            assertTrue(h.approveViaGui(pub, h.quest()));
            assertEquals(QuestStatus.COMPLETED, h.quest().status());
            verify(pub).sendMessage(contains("押金返还：" + expected(refund)));
            verify(acc).sendMessage(contains("报酬和押金发放：" + expected(payout)));
            verify(pub).sendMessage(contains("本次未向背包发放物品"));
            verify(acc, never()).sendMessage(contains("已到账"));
            if (refund.equals("absent")) {
                verify(h.economy(), never()).depositPlayer(any(OfflinePlayer.class), anyDouble());
            } else {
                var order = inOrder(h.economy());
                order.verify(h.economy()).depositPlayer(pub, 100);
                order.verify(h.economy()).depositPlayer(
                        argThat((OfflinePlayer p) -> acc.getUniqueId().equals(p.getUniqueId())), eq(600d));
                verify(h.economy(), times(2)).depositPlayer(any(OfflinePlayer.class), anyDouble());
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void inventoryReceiptDistinguishesDirectDeliveryFromOverflow(boolean overflow) {
        try (var h = new SettlementHarness(dir)) {
            var pub = h.player("发布方");
            var acc = h.player("接取方");
            h.publish(pub, 500, 100);
            h.acceptViaBoard(acc, h.quest());
            assertTrue(h.submitViaGui(acc, h.quest()));
            var id = h.quest().id();
            var item = mock(ItemStack.class);
            when(h.warehouse().load(id)).thenReturn(Map.of(0, item));
            var left = new HashMap<Integer, ItemStack>();
            if (overflow) left.put(0, item);
            when(pub.getInventory().addItem(item)).thenReturn(left);
            var world = mock(World.class);
            when(pub.getWorld()).thenReturn(world);

            assertTrue(h.approveViaGui(pub, h.quest()));
            assertEquals(QuestStatus.COMPLETED, h.quest().status());
            verify(pub.getInventory()).addItem(item);
            verify(world, times(overflow ? 1 : 0)).dropItemNaturally(pub.getLocation(), item);
            verify(h.warehouse()).delete(id);
            verify(pub).sendMessage(contains(overflow ? "背包未全部收下" : "本次发放的物品已放入背包"));
        }
    }

    private static EconomyResponse response(String state) {
        if (state.equals("missing")) return null;
        if (state.equals("untyped")) return new EconomyResponse(0, 0, null, "");
        return new EconomyResponse(0, 0, state.equals("success") ? EconomyResponse.ResponseType.SUCCESS
                : EconomyResponse.ResponseType.FAILURE, "");
    }

    private static String expected(String state) {
        return state.equals("success") ? "经济服务返回成功" : "§e未取得成功回执";
    }
}
