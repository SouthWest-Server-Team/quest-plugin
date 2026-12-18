package com.xinantown.quest;

import com.xinantown.quest.model.Board;
import com.xinantown.quest.model.Quest;
import com.xinantown.quest.model.QuestFilter;
import com.xinantown.quest.model.QuestStatus;
import com.xinantown.quest.persistence.BoardStore;
import com.xinantown.quest.persistence.QuestStore;
import com.xinantown.quest.persistence.ViolationStore;
import com.xinantown.quest.persistence.WarehouseStore;
import com.xinantown.quest.persistence.YamlBoardStore;
import com.xinantown.quest.persistence.YamlQuestStore;
import com.xinantown.quest.persistence.YamlViolationStore;
import com.xinantown.quest.persistence.YamlWarehouseStore;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 持久化接缝（seam）验收测试。
 *
 * <p>三件事各自钉住一条不可回退的约束：
 * <ol>
 *   <li>Manager 只经 {@code *Store} 读写 —— 注入内存实现后行为不变，且「写入」只能发生在
 *       注入的 store 上（Manager 自己没有第二条落盘路径）；真实文件落盘由各
 *       {@code *fileConstructor_*} 用例守；</li>
 *   <li>YAML 实现的落盘格式逐键不变 —— 直接读回 yml 断言键名与值，防止「重构顺手改了格式」；</li>
 *   <li>接口签名里不许出现 Bukkit 配置类型 —— 否则接缝又和 YAML 焊死。</li>
 * </ol>
 *
 * <p>本类位于 {@code com.xinantown.quest} 包：四个 Manager 的注入口是包内可见的，
 * 与仓里既有的 Manager 测试同包即可直接构造，不需要再开一个 {@code PersistenceSeamAccess} 桥。
 */
class PersistenceSeamTest {

    @TempDir
    Path tempDir;

    private static final Logger LOG = Logger.getLogger("persistence-seam");

    private static Quest fullQuest(UUID id) {
        return new Quest(id, "全套字段委托", UUID.randomUUID(), "发布者", true,
                "material", "钻石 × 64", 1000.5, 500.25,
                111111L, 222222L, QuestStatus.ACCEPTED,
                UUID.randomUUID(), "接取者", true, 2,
                "11111111-2222-3333-4444-555555555555", "Alpha城");
    }

    // ==================== 1. 注入内存实现：写入只发生在 store 上 ====================

    /**
     * 「不落盘」的可证伪形式是：Manager 的每一次写入都必须落在注入的 store 上
     * （saveCount + store 内容断言）—— 它没有别的持久化出口。
     *
     * <p>基线里那条 {@code assertFalse(Files.exists(tempDir.resolve("quests.yml")))} 已删除：
     * tempDir 从来没传给任何构造器，它恒真、不是守卫。真正的文件落盘由
     * {@code questDataManager_fileConstructor_writesQuestsYmlUnderDataFolder} 守。
     */
    @Test
    void questDataManager_withInMemoryStore_keepsBehaviorAndWritesNoFile() {
        InMemoryQuestStore store = new InMemoryQuestStore();
        QuestDataManager manager = new QuestDataManager(store, LOG);
        int[] changes = {0};
        manager.setChangeListener(() -> changes[0]++);

        Quest quest = fullQuest(UUID.randomUUID());
        manager.saveAll(List.of(quest));

        assertEquals(List.of(quest), manager.loadAll());
        assertEquals(1, changes[0], "变更回调仍由 saveAll 触发");
        assertEquals(1, store.saveCount, "saveAll 必须经 store 落盘（删掉 store.saveAll 后这条立刻红）");
        assertEquals(List.of(quest), store.quests, "store 收到的必须就是这次写入的委托");
    }

    /**
     * 首次加载路径：缓存为空时必须真的读 store —— 基线只测了「先 saveAll 再 loadAll」，
     * 那时 cache 已经被 saveAll 填好，store 根本没被读过。
     */
    @Test
    void questDataManager_firstLoadAll_readsThroughStore() {
        Quest quest = fullQuest(UUID.randomUUID());
        InMemoryQuestStore store = new InMemoryQuestStore(List.of(quest));
        QuestDataManager manager = new QuestDataManager(store, LOG);

        assertEquals(List.of(quest), manager.loadAll(), "首次 loadAll 必须从 store 读出来");
        assertEquals(1, store.loadCount, "首次读取必须经过 store");

        assertEquals(List.of(quest), manager.loadAll());
        assertEquals(1, store.loadCount, "第二次读取走缓存，不再打扰 store");
    }

    /** 缓存必须是 store 返回值的拷贝：store 事后改自己的列表，不能反向改到 Manager 的缓存。 */
    @Test
    void questDataManager_cacheIsSnapshotOfStoreNotLiveReference() {
        Quest first = fullQuest(UUID.randomUUID());
        AliasingQuestStore store = new AliasingQuestStore(first);
        QuestDataManager manager = new QuestDataManager(store, LOG);

        assertEquals(List.of(first), manager.loadAll());
        store.quests.clear(); // store 交出去的是活引用，之后又改了

        assertEquals(List.of(first), manager.loadAll(), "缓存必须与 store 的后续改动脱钩");
    }

    @Test
    void boardManager_withInMemoryStore_keepsBehaviorAndWritesNoFile() {
        InMemoryBoardStore store = new InMemoryBoardStore();
        BoardManager manager = new BoardManager(store, LOG);
        Location loc = location("world", 10, 64, 20);

        Board board = manager.createBoard(loc, "center", QuestFilter.ALL, "town-1");

        assertEquals(board, manager.findBoard(loc));
        assertEquals(List.of(board), manager.getCenterBoards());
        assertEquals(board, store.snapshot.boards().get(board.id()));
        assertTrue(store.saveCount > 0, "增删必须经 store 落盘");
        assertEquals(2, store.snapshot.nextId(), "自增计数器必须与板子一起写进同一份快照");
    }

    @Test
    void violationManager_withInMemoryStore_keepsBehaviorAndWritesNoFile() {
        InMemoryViolationStore store = new InMemoryViolationStore();
        ViolationManager manager = new ViolationManager(store, LOG);

        manager.addViolation("Alpha");

        assertTrue(manager.isBanned("alpha"), "城邦名大小写不敏感");
        assertTrue(manager.getBanEnd("ALPHA") > System.currentTimeMillis());
        assertEquals(1, store.records.get("alpha").count());
        assertEquals(1, store.saveCount, "addViolation 必须经 store 落盘");
    }

    @Test
    void warehouseManager_withInMemoryStore_keepsBehaviorAndWritesNoFile() {
        InMemoryWarehouseStore store = new InMemoryWarehouseStore();
        WarehouseManager manager = new WarehouseManager(store, LOG);
        UUID questId = UUID.randomUUID();
        Map<Integer, ItemStack> items = Map.of(3, stack(new byte[]{1, 2, 3}));

        manager.save(questId, items);
        assertEquals(items, manager.load(questId));
        assertEquals(1, store.saveCount, "save 必须经 store 落盘");
        assertEquals(items, store.items.get(questId));

        manager.delete(questId);
        assertTrue(manager.load(questId).isEmpty());
        assertEquals(1, store.deleteCount, "delete 必须经 store");
    }

    // ==================== 1b. 生产 File 构造器：真的落到 <dataFolder>/xxx.yml ====================
    // 这组用例替代了四条恒真的 assertFalse(Files.exists(tempDir.resolve(...)))：那些断言里
    // tempDir 从未传给任何构造器，永远为真；这里让 File 构造器真的参与，断言文件真的出现。

    @Test
    void questDataManager_fileConstructor_writesQuestsYmlUnderDataFolder() {
        File file = tempDir.resolve("quests.yml").toFile();
        Quest quest = fullQuest(UUID.randomUUID());

        new QuestDataManager(file, LOG).saveAll(List.of(quest));

        assertTrue(file.isFile(), "生产构造器必须把委托写到 <dataFolder>/quests.yml");
        assertTrue(YamlConfiguration.loadConfiguration(file)
                        .contains("quests." + quest.id() + ".title"),
                "落盘键路径必须仍是 quests.<uuid>.title");

        List<Quest> reloaded = new QuestDataManager(file, LOG).loadAll();
        assertEquals(1, reloaded.size(), "换一个 Manager 实例（= 重启）必须能读回");
        assertEquals(quest.id(), reloaded.get(0).id());
        assertEquals("Alpha城", reloaded.get(0).townName());
    }

    @Test
    void boardManager_fileConstructor_writesBoardsYmlUnderDataFolder() {
        BoardManager manager = new BoardManager(tempDir.toFile(), LOG);

        Board board = manager.createBoard(location("world", 1, 64, 2), "center", QuestFilter.ALL, "town-1");

        File file = new File(tempDir.toFile(), "boards.yml");
        assertTrue(file.isFile(), "生产构造器必须把板子写到 <dataFolder>/boards.yml");
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        assertEquals("world", cfg.getString("boards." + board.id() + ".world"));
        assertEquals("town-1", cfg.getString("boards." + board.id() + ".townId"));
        assertEquals(2, cfg.getInt("_next_id"), "计数器必须随板子一起落盘（否则重启后复用 id）");
    }

    @Test
    void violationManager_fileConstructor_writesViolationsYmlUnderDataFolder() {
        ViolationManager manager = new ViolationManager(tempDir.toFile(), LOG);

        manager.addViolation("Alpha");

        File file = new File(tempDir.toFile(), "violations.yml");
        assertTrue(file.isFile(), "生产构造器必须把违约记录写到 <dataFolder>/violations.yml");
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        assertEquals(1, cfg.getInt("alpha.count"));
        assertTrue(cfg.getLong("alpha.bannedUntil") > System.currentTimeMillis());
        assertTrue(new ViolationManager(tempDir.toFile(), LOG).isBanned("ALPHA"),
                "重启后封禁必须还在（键必须是查询时用的小写城邦名）");
    }

    @Test
    void warehouseManager_fileConstructor_writesWarehouseFileUnderDataFolder() {
        WarehouseManager manager = new WarehouseManager(tempDir.toFile(), LOG);
        UUID questId = UUID.randomUUID();
        byte[] bytes = {4, 5, 6};

        manager.save(questId, Map.of(3, stack(bytes)));

        File file = new File(new File(tempDir.toFile(), "warehouses"), questId + ".yml");
        assertTrue(file.isFile(), "生产构造器必须把仓库写到 <dataFolder>/warehouses/<questId>.yml");
        assertEquals(Base64.getEncoder().encodeToString(bytes),
                YamlConfiguration.loadConfiguration(file).getString("3"));
    }

    /** C-5：过期记录被 isBanned 清理后必须落盘，否则重启后已过期城邦会「复活」。 */
    @Test
    void violationManager_expiredRecordIsClearedByIsBannedAndPersisted() {
        InMemoryViolationStore store = new InMemoryViolationStore();
        store.records.put("alpha", new ViolationStore.Record(2, System.currentTimeMillis() - 60_000L));
        ViolationManager manager = new ViolationManager(store, LOG);

        assertFalse(manager.isBanned("ALPHA"), "已过期 ⇒ 不再封禁");
        assertEquals(0, manager.getBanEnd("alpha"));
        assertEquals(1, store.saveCount, "清理过期记录后必须落盘（删掉 save() 后这条立刻红）");
        assertFalse(store.records.containsKey("alpha"), "内存里也必须删掉");
    }

    /**
     * 旧格式槽位（ItemStack 对象被写成嵌套段）：<b>读取失败只跳过该槽、不炸整文件</b>。
     *
     * <p>先说清楚做不到什么：当前 Paper API 的 {@code MemorySection.getItemStack} 是
     * 「get + isInstance」——它只把<b>已经是 ItemStack 的对象</b>取出来，不会把嵌套段反序列化回
     * 物品（实测：嵌套段恒返回 {@code null}，既不抛异常也不记日志；而带 {@code ==} 类型键的
     * 真旧档在 YAML 装载阶段就被构造掉了）。所以这条分支<b>拿不回</b>老物品，这是抽接缝
     * 之前就存在的缺陷，本次重构原样搬运、不在此处修 —— 本测试因此<b>不</b>声称「能读出」。
     *
     * <p>可证伪的事实：坏槽位只跳过自己，同一文件里其它槽位照常读出。这里用
     * {@code mockStatic} 给 {@code deserializeBytes} 提供一个可用的 ItemStack，
     * 代表「服务端注册表可用」的真实环境。
     */
    @Test
    void warehouseStore_legacySectionSlot_isSkippedWithoutBreakingOtherSlots() throws Exception {
        File folder = tempDir.toFile();
        UUID questId = UUID.randomUUID();
        File warehouses = new File(folder, "warehouses");
        assertTrue(warehouses.mkdirs());
        Files.writeString(new File(warehouses, questId + ".yml").toPath(),
                "5:\n  v: 3465\n  type: STONE\n"
                        + "7: " + Base64.getEncoder().encodeToString(new byte[]{1, 2, 3}) + "\n",
                StandardCharsets.UTF_8);

        ItemStack good = stack(new byte[]{1, 2, 3});
        try (MockedStatic<ItemStack> itemStack = Mockito.mockStatic(ItemStack.class,
                Mockito.withSettings().defaultAnswer(Mockito.CALLS_REAL_METHODS))) {
            itemStack.when(() -> ItemStack.deserializeBytes(any(byte[].class))).thenReturn(good);

            Map<Integer, ItemStack> items = new YamlWarehouseStore(folder, LOG).load(questId);

            assertEquals(Map.of(7, good), items,
                    "槽 5 读不出来只跳过它自己；槽 7 必须照常读出（整份文件不能因为这个坏槽位失败）");
        }
    }

    /**
     * 旧格式（{@code ConfigurationSection}）分支的存在性守卫。
     *
     * <p>为什么只能是源码守卫：见上一条测试 —— 该分支里的 {@code cfg.getItemStack(key)}
     * 在当前 API 下恒返回 {@code null}，既不抛异常也不记日志，「走到」与「走到 else」
     * 的运行时结果完全相同，任何行为断言都无法区分。删掉分支就只能靠源码断言变红。
     * 与本类既有的 {@code storeInterfaceSources_*} / {@code managers_noLongerReference*}
     * 守卫是同一手法。
     */
    @Test
    void yamlWarehouseStore_keepsLegacyConfigurationSectionBranch() throws Exception {
        Path source = Path.of("src", "main", "java", "com", "xinantown", "quest", "persistence",
                "YamlWarehouseStore.java");
        String text = Files.readString(source, StandardCharsets.UTF_8);

        assertTrue(text.contains("raw instanceof ConfigurationSection"),
                "旧格式嵌套段分支被删了：老存档的槽位连尝试都不会做");
        assertTrue(text.contains("cfg.getItemStack("),
                "旧格式分支必须仍然调用 cfg.getItemStack(...)");
    }

    // ==================== 2. 落盘格式逐键不变 ====================

    @Test
    void yamlQuestStore_writesEveryFieldUnderQuestIdKey() throws Exception {
        File file = tempDir.resolve("quests.yml").toFile();
        Quest quest = fullQuest(UUID.randomUUID());

        new YamlQuestStore(file, LOG).saveAll(List.of(quest));

        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(file);
        String base = "quests." + quest.id();
        assertEquals("全套字段委托", cfg.getString(base + ".title"));
        assertEquals(quest.publisherId().toString(), cfg.getString(base + ".publisherId"));
        assertEquals("发布者", cfg.getString(base + ".publisherName"));
        assertTrue(cfg.getBoolean(base + ".isTownQuest"));
        assertEquals("material", cfg.getString(base + ".questType"));
        assertEquals("钻石 × 64", cfg.getString(base + ".description"));
        assertEquals(1000.5, cfg.getDouble(base + ".reward"), 1e-9);
        assertEquals(500.25, cfg.getDouble(base + ".deposit"), 1e-9);
        assertEquals(111111L, cfg.getLong(base + ".acceptDeadline"));
        assertEquals(222222L, cfg.getLong(base + ".completeDeadline"));
        assertEquals("ACCEPTED", cfg.getString(base + ".status"));
        assertEquals(quest.acceptorId().toString(), cfg.getString(base + ".acceptorId"));
        assertEquals("接取者", cfg.getString(base + ".acceptorName"));
        assertTrue(cfg.getBoolean(base + ".isTownAcceptor"));
        assertEquals(2, cfg.getInt(base + ".rejectCount"));
        assertEquals("11111111-2222-3333-4444-555555555555", cfg.getString(base + ".townId"));
        assertEquals("Alpha城", cfg.getString(base + ".townName"));

        // 除逐键断言外再钉一次整体文本：键顺序/缩进/缺键省略规则也属于「落盘格式」，
        // 只查键值的话，把 acceptorId 改成永远写空串仍然会绿。
        String raw = Files.readString(file.toPath(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertEquals("""
                quests:
                  %s:
                    title: 全套字段委托
                    publisherId: %s
                    publisherName: 发布者
                    isTownQuest: true
                    questType: material
                    description: 钻石 × 64
                    reward: 1000.5
                    deposit: 500.25
                    acceptDeadline: 111111
                    completeDeadline: 222222
                    status: ACCEPTED
                    acceptorId: %s
                    acceptorName: 接取者
                    isTownAcceptor: true
                    rejectCount: 2
                    townId: 11111111-2222-3333-4444-555555555555
                    townName: Alpha城
                """.formatted(quest.id(), quest.publisherId(), quest.acceptorId()), raw);
    }

    @Test
    void yamlBoardStore_writesCountersAndBoardFields() throws Exception {
        File folder = tempDir.toFile();
        Board board = new Board("board_7", "world", 10, 64, 20, "display", 3,
                QuestFilter.TOWN, "town-9");

        new YamlBoardStore(folder, LOG).save(new BoardStore.Snapshot(
                new LinkedHashMap<>(Map.of(board.id(), board)), 8, 4));

        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(new File(folder, "boards.yml"));
        assertEquals(8, cfg.getInt("_next_id"));
        assertEquals(4, cfg.getInt("_next_group_id"));
        assertEquals("world", cfg.getString("boards.board_7.world"));
        assertEquals(10, cfg.getInt("boards.board_7.x"));
        assertEquals(64, cfg.getInt("boards.board_7.y"));
        assertEquals(20, cfg.getInt("boards.board_7.z"));
        assertEquals("display", cfg.getString("boards.board_7.type"));
        assertEquals(3, cfg.getInt("boards.board_7.group_id"));
        assertEquals("TOWN", cfg.getString("boards.board_7.quest_filter"));
        assertEquals("town-9", cfg.getString("boards.board_7.townId"));

        // 计数器必须写在 boards 段之外、且排在它前面（与重构前一致）。
        String raw = Files.readString(new File(folder, "boards.yml").toPath(), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        assertEquals("""
                _next_id: 8
                _next_group_id: 4
                boards:
                  board_7:
                    world: world
                    x: 10
                    y: 64
                    z: 20
                    type: display
                    group_id: 3
                    quest_filter: TOWN
                    townId: town-9
                """, raw);
    }

    @Test
    void yamlViolationStore_writesSameBytesAsBefore() throws Exception {
        File folder = tempDir.toFile();

        new YamlViolationStore(folder, LOG).save(Map.of("alpha", new ViolationStore.Record(2, 123456789L)));

        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(new File(folder, "violations.yml"));
        assertEquals(2, cfg.getInt("alpha.count"));
        assertEquals(123456789L, cfg.getLong("alpha.bannedUntil"));

        // 逐字节钉住真实落盘形态。注意：代码里用的是点路径键（"alpha.count"），但 Bukkit 的
        // YamlConfiguration.set 会把它写成「嵌套段」而不是一行 alpha.count: 2 —— 抽接缝前就是
        // 这样，重构只许原样搬运，所以这里断言的是嵌套形态本身，不是点路径的文本形态。
        String raw = Files.readString(new File(folder, "violations.yml").toPath(), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        assertEquals("alpha:\n  count: 2\n  bannedUntil: 123456789\n", raw);
    }

    @Test
    void yamlWarehouseStore_writesBase64UnderSlotKey() throws Exception {
        File folder = tempDir.toFile();
        UUID questId = UUID.randomUUID();
        byte[] bytes = {9, 8, 7, 6};
        ItemStack stack = stack(bytes);

        new YamlWarehouseStore(folder, LOG).save(questId, Map.of(3, stack));

        File expected = new File(new File(folder, "warehouses"), questId + ".yml");
        assertTrue(expected.isFile(), "仓库文件路径必须是 warehouses/<questId>.yml");
        YamlConfiguration cfg = YamlConfiguration.loadConfiguration(expected);
        assertEquals(Base64.getEncoder().encodeToString(bytes), cfg.getString("3"));

        // 槽位键是数字字符串，Bukkit 写出时会加引号（'3'）—— 这一形态与重构前一致，必须钉住。
        String raw = Files.readString(expected.toPath(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        assertEquals("'3': " + Base64.getEncoder().encodeToString(bytes) + "\n", raw);
    }

    // ==================== 3. 旧数据兼容 ====================

    @Test
    void boardStore_readsLegacyBoardWithoutTownId() throws Exception {
        File folder = tempDir.toFile();
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("_next_id", 5);
        cfg.set("_next_group_id", 2);
        cfg.set("boards.board_1.world", "world");
        cfg.set("boards.board_1.x", 1);
        cfg.set("boards.board_1.y", 2);
        cfg.set("boards.board_1.z", 3);
        cfg.set("boards.board_1.type", "display");
        cfg.set("boards.board_1.group_id", 1);
        cfg.set("boards.board_1.quest_filter", "ALL");
        cfg.save(new File(folder, "boards.yml"));

        BoardStore.Snapshot snapshot = new YamlBoardStore(folder, LOG).load();

        assertEquals(5, snapshot.nextId());
        assertEquals(2, snapshot.nextGroupId());
        Board legacy = snapshot.boards().get("board_1");
        assertNotNull(legacy, "缺 townId 的历史板子不许在读取时消失");
        assertNull(legacy.townId());
        assertFalse(legacy.isTownBound());
        assertEquals(QuestFilter.ALL, legacy.questFilter());
    }

    @Test
    void violationStore_readsLegacyFlatDottedKeys() throws Exception {
        File folder = tempDir.toFile();
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("alphacity.count", 3);
        cfg.set("alphacity.bannedUntil", 999L);
        cfg.save(new File(folder, "violations.yml"));

        Map<String, ViolationStore.Record> records = new YamlViolationStore(folder, LOG).load();

        assertEquals(1, records.size());
        assertEquals(3, records.get("alphacity").count());
        assertEquals(999L, records.get("alphacity").bannedUntil());
    }

    /** 真·手写扁平文件（一行一个点路径键）也必须读得出来 —— 旧版本可能被人工编辑过。 */
    @Test
    void violationStore_readsHandWrittenFlatFile() throws Exception {
        File folder = tempDir.toFile();
        Files.writeString(new File(folder, "violations.yml").toPath(),
                "beta.count: 4\nbeta.bannedUntil: 777\n", StandardCharsets.UTF_8);

        Map<String, ViolationStore.Record> records = new YamlViolationStore(folder, LOG).load();

        assertEquals(4, records.get("beta").count());
        assertEquals(777L, records.get("beta").bannedUntil());
    }

    // ==================== 4. 接口洁净性 ====================

    @Test
    void storeInterfaces_exposeNoBukkitConfigurationTypes() {
        // 接口本身没有 record 组件（getRecordComponents() 对 interface 恒为 null），
        // 所以要检查的 record 必须显式列进来 —— 否则这一段是死代码。
        List<Class<?>> apiTypes = List.of(QuestStore.class, BoardStore.class,
                ViolationStore.class, WarehouseStore.class,
                BoardStore.Snapshot.class, ViolationStore.Record.class);
        assertNotNull(BoardStore.Snapshot.class.getRecordComponents(), "Snapshot 必须仍是 record");
        assertNotNull(ViolationStore.Record.class.getRecordComponents(), "Record 必须仍是 record");

        List<String> offenders = new ArrayList<>();
        Set<Class<?>> seen = new LinkedHashSet<>();
        for (Class<?> type : apiTypes) {
            if (!seen.add(type)) continue;
            for (Method m : type.getMethods()) {
                checkType(type, m.getName() + " 返回类型", m.getReturnType(), offenders);
                for (Class<?> p : m.getParameterTypes()) {
                    checkType(type, m.getName() + " 参数", p, offenders);
                }
            }
            RecordComponent[] components = type.getRecordComponents();
            if (components == null) continue;
            for (RecordComponent component : components) {
                checkType(type, "record 组件 " + component.getName(), component.getType(), offenders);
            }
        }
        assertTrue(offenders.isEmpty(), "接口签名里出现了持久化细节类型: " + offenders);
    }

    @Test
    void storeInterfaceSources_doNotImportFileOrBukkitConfiguration() throws Exception {
        for (String name : List.of("QuestStore", "BoardStore", "ViolationStore", "WarehouseStore")) {
            Path source = Path.of("src", "main", "java", "com", "xinantown", "quest", "persistence", name + ".java");
            assertTrue(Files.exists(source), "缺少接口源文件: " + source);
            String text = Files.readString(source, StandardCharsets.UTF_8);
            assertFalse(text.contains("org.bukkit.configuration"), name + " 不得引用 Bukkit 配置包");
            assertFalse(text.contains("java.io."), name + " 不得引用 java.io");
            assertFalse(text.contains("java.nio.file"), name + " 不得引用 java.nio.file");
        }
    }

    /** ADR-0029 §4：只能用 YAML 表达（整表覆盖 / 整快照）的接口，javadoc 必须写明换 SQLite 时怎么重构。 */
    @Test
    void storeInterfaceSources_stateHowToRefactorForSqlite() throws Exception {
        for (String name : List.of("QuestStore", "BoardStore", "ViolationStore", "WarehouseStore")) {
            Path source = Path.of("src", "main", "java", "com", "xinantown", "quest", "persistence", name + ".java");
            String text = Files.readString(source, StandardCharsets.UTF_8);
            assertTrue(text.contains("SQLite"), name + " 的 javadoc 必须写明换 SQLite 时怎么重构（ADR-0029 §4）");
            assertTrue(text.contains("重构"), name + " 的 javadoc 必须给出重构方向，而不只是提一句 SQLite");
        }
    }

    /**
     * Manager 一侧的静态守卫：一旦有人为了「省事」把 YAML 读写塞回 Manager，
     * 运行时那几条内存注入测试可能仍然绿（缓存还在），但这条会立刻红。
     */
    @Test
    void managers_noLongerReferenceBukkitConfigurationOrYamlStoreInternals() throws Exception {
        List<String> offenders = new ArrayList<>();
        for (String name : List.of("QuestDataManager", "BoardManager", "ViolationManager", "WarehouseManager")) {
            Path source = Path.of("src", "main", "java", "com", "xinantown", "quest", name + ".java");
            assertTrue(Files.exists(source), "缺少 Manager 源文件: " + source);
            String text = Files.readString(source, StandardCharsets.UTF_8);
            if (text.contains("org.bukkit.configuration")) offenders.add(name + " 引用了 Bukkit 配置包");
            if (text.contains("YamlConfiguration")) offenders.add(name + " 直接使用了 YamlConfiguration");
            if (text.contains("ConfigurationSection")) offenders.add(name + " 直接使用了 ConfigurationSection");
            if (!text.contains("Store")) offenders.add(name + " 没有引用任何 Store 接缝");
        }
        assertTrue(offenders.isEmpty(), "Manager 又把持久化焊回自己身上了: " + offenders);
    }

    private static void checkType(Class<?> owner, String where, Class<?> type, List<String> offenders) {
        String pkg = type.getPackageName();
        if (pkg.startsWith("org.bukkit.configuration") || pkg.startsWith("java.io")
                || pkg.startsWith("java.nio.file")) {
            offenders.add(owner.getSimpleName() + "." + where + " = " + type.getName());
        }
    }

    // ==================== 测试替身 ====================

    /** 只做内存存取的 QuestStore：计数 + 暴露内部列表，用来证明 Manager 的写入确实经接缝。 */
    private static final class InMemoryQuestStore implements QuestStore {
        private final List<Quest> quests = new ArrayList<>();
        private int loadCount;
        private int saveCount;

        InMemoryQuestStore() {
        }

        InMemoryQuestStore(List<Quest> initial) {
            this.quests.addAll(initial);
        }

        @Override public List<Quest> loadAll() {
            loadCount++;
            return new ArrayList<>(quests);
        }

        @Override public void saveAll(List<Quest> saved) {
            saveCount++;
            quests.clear();
            quests.addAll(saved);
        }
    }

    /** 故意把内部列表当活引用交出去的 store：用来证明 Manager 的缓存是拷贝而不是别名。 */
    private static final class AliasingQuestStore implements QuestStore {
        private final List<Quest> quests = new ArrayList<>();

        AliasingQuestStore(Quest... initial) {
            this.quests.addAll(List.of(initial));
        }

        @Override public List<Quest> loadAll() {
            return quests;
        }

        @Override public void saveAll(List<Quest> saved) {
            quests.clear();
            quests.addAll(saved);
        }
    }

    private static final class InMemoryBoardStore implements BoardStore {
        private Snapshot snapshot = new Snapshot(new LinkedHashMap<>(), 1, 1);
        private int saveCount;

        @Override public Snapshot load() { return snapshot; }
        @Override public void save(Snapshot snapshot) { this.snapshot = snapshot; this.saveCount++; }
    }

    private static final class InMemoryViolationStore implements ViolationStore {
        private final Map<String, Record> records = new LinkedHashMap<>();
        private int saveCount;

        @Override public Map<String, Record> load() { return new LinkedHashMap<>(records); }

        @Override public void save(Map<String, Record> snapshot) {
            this.saveCount++;
            this.records.clear();
            this.records.putAll(snapshot);
        }
    }

    private static final class InMemoryWarehouseStore implements WarehouseStore {
        private final Map<UUID, Map<Integer, ItemStack>> items = new HashMap<>();
        private int saveCount;
        private int deleteCount;

        @Override public Map<Integer, ItemStack> load(UUID questId) {
            return new LinkedHashMap<>(items.getOrDefault(questId, Map.of()));
        }

        @Override public void save(UUID questId, Map<Integer, ItemStack> contents) {
            saveCount++;
            items.put(questId, new LinkedHashMap<>(contents));
        }

        @Override public void delete(UUID questId) {
            deleteCount++;
            items.remove(questId);
        }
    }

    private static Location location(String world, int x, int y, int z) {
        World w = mock(World.class);
        when(w.getName()).thenReturn(world);
        Location loc = mock(Location.class);
        when(loc.getWorld()).thenReturn(w);
        when(loc.getBlockX()).thenReturn(x);
        when(loc.getBlockY()).thenReturn(y);
        when(loc.getBlockZ()).thenReturn(z);
        return loc;
    }

    /**
     * 真实 ItemStack 在无服务端注册表的单测环境里构造不出来（Material 静态初始化要 RegistryAccess），
     * 所以用替身：只需 serializeAsBytes / clone / getType 三个被持久化用到的行为。
     */
    private static ItemStack stack(byte[] bytes) {
        ItemStack stack = mock(ItemStack.class);
        when(stack.getType()).thenReturn(Material.STONE);
        when(stack.clone()).thenReturn(stack);
        when(stack.serializeAsBytes()).thenReturn(bytes);
        return stack;
    }
}
