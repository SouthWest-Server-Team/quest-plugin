package com.xinantown.quest.persistence;

import com.xinantown.quest.BoardManager;
import com.xinantown.quest.PersistenceSeamAccess;
import com.xinantown.quest.QuestDataManager;
import com.xinantown.quest.ViolationManager;
import com.xinantown.quest.WarehouseManager;
import com.xinantown.quest.model.Board;
import com.xinantown.quest.model.Quest;
import com.xinantown.quest.model.QuestFilter;
import com.xinantown.quest.model.QuestStatus;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 持久化接缝（seam）验收测试。
 *
 * <p>三件事各自钉住一条不可回退的约束：
 * <ol>
 *   <li>Manager 只经 {@code *Store} 落盘 —— 注入内存实现后行为不变，且磁盘上不出现数据文件；</li>
 *   <li>YAML 实现的落盘格式逐键不变 —— 直接读回 yml 断言键名与值，防止「重构顺手改了格式」；</li>
 *   <li>接口签名里不许出现 Bukkit 配置类型 —— 否则接缝又和 YAML 焊死。</li>
 * </ol>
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

    // ==================== 1. 注入内存实现：行为不变、不碰磁盘 ====================

    @Test
    void questDataManager_withInMemoryStore_keepsBehaviorAndWritesNoFile() {
        InMemoryQuestStore store = new InMemoryQuestStore();
        QuestDataManager manager = PersistenceSeamAccess.questDataManager(store, LOG);
        int[] changes = {0};
        manager.setChangeListener(() -> changes[0]++);

        Quest quest = fullQuest(UUID.randomUUID());
        manager.saveAll(List.of(quest));

        assertEquals(List.of(quest), manager.loadAll());
        assertEquals(1, changes[0], "变更回调仍由 saveAll 触发");
        assertFalse(Files.exists(tempDir.resolve("quests.yml")), "注入内存实现后不许再落 quests.yml");
    }

    @Test
    void boardManager_withInMemoryStore_keepsBehaviorAndWritesNoFile() {
        InMemoryBoardStore store = new InMemoryBoardStore();
        BoardManager manager = PersistenceSeamAccess.boardManager(store, LOG);
        Location loc = location("world", 10, 64, 20);

        Board board = manager.createBoard(loc, "center", QuestFilter.ALL, "town-1");

        assertEquals(board, manager.findBoard(loc));
        assertEquals(List.of(board), manager.getCenterBoards());
        assertEquals(board, store.snapshot.boards().get(board.id()));
        assertTrue(store.saveCount > 0, "增删必须经 store 落盘");
        assertFalse(Files.exists(tempDir.resolve("boards.yml")), "注入内存实现后不许再落 boards.yml");
    }

    @Test
    void violationManager_withInMemoryStore_keepsBehaviorAndWritesNoFile() {
        InMemoryViolationStore store = new InMemoryViolationStore();
        ViolationManager manager = PersistenceSeamAccess.violationManager(store, LOG);

        manager.addViolation("Alpha");

        assertTrue(manager.isBanned("alpha"), "城邦名大小写不敏感");
        assertTrue(manager.getBanEnd("ALPHA") > System.currentTimeMillis());
        assertEquals(1, store.records.get("alpha").count());
        assertFalse(Files.exists(tempDir.resolve("violations.yml")), "注入内存实现后不许再落 violations.yml");
    }

    @Test
    void warehouseManager_withInMemoryStore_keepsBehaviorAndWritesNoFile() {
        InMemoryWarehouseStore store = new InMemoryWarehouseStore();
        WarehouseManager manager = PersistenceSeamAccess.warehouseManager(store, LOG);
        UUID questId = UUID.randomUUID();
        Map<Integer, ItemStack> items = Map.of(3, stack(new byte[]{1, 2, 3}));

        manager.save(questId, items);
        assertEquals(items, manager.load(questId));

        manager.delete(questId);
        assertTrue(manager.load(questId).isEmpty());
        assertFalse(Files.exists(tempDir.resolve("warehouses")), "注入内存实现后不许再建 warehouses 目录");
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

    /** 旧格式（ItemStack 对象直接写进 yml ⇒ 嵌套段）必须仍能读出，不许让老仓库物品消失。 */
    @Test
    void warehouseStore_stillReadsLegacyConfigurationSectionFormat() throws Exception {
        File folder = tempDir.toFile();
        UUID questId = UUID.randomUUID();
        File warehouses = new File(folder, "warehouses");
        assertTrue(warehouses.mkdirs());
        Files.writeString(new File(warehouses, questId + ".yml").toPath(),
                "5:\n  ==: org.bukkit.inventory.ItemStack\n  v: 3465\n  type: STONE\n", StandardCharsets.UTF_8);

        Map<Integer, ItemStack> items = new YamlWarehouseStore(folder, LOG).load(questId);

        // 这里断言的是「走的是 ConfigurationSection 分支且不抛」：单测环境没有服务端注册表，
        // ItemStack 反序列化会失败并落进 catch（记 warning、跳过该槽位），
        // 关键是它不被当成字符串分支去 Base64 解码，也不会让整个文件读取失败。
        assertTrue(items.isEmpty(), "无法反序列化的旧槽位应跳过而不是抛异常");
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
        List<Class<?>> interfaces = List.of(QuestStore.class, BoardStore.class,
                ViolationStore.class, WarehouseStore.class);
        List<String> offenders = new ArrayList<>();
        for (Class<?> type : interfaces) {
            for (Method m : type.getMethods()) {
                checkType(type, m.getName() + " 返回类型", m.getReturnType(), offenders);
                for (Class<?> p : m.getParameterTypes()) {
                    checkType(type, m.getName() + " 参数", p, offenders);
                }
            }
            RecordComponent[] components = type.getRecordComponents();
            if (components == null) continue; // 普通接口没有 record 组件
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

    /** 只做内存存取的 QuestStore：用来证明 Manager 的读写都走接缝。 */
    private static final class InMemoryQuestStore implements QuestStore {
        private List<Quest> quests = List.of();

        @Override public List<Quest> loadAll() { return new ArrayList<>(quests); }
        @Override public void saveAll(List<Quest> quests) { this.quests = new ArrayList<>(quests); }
    }

    private static final class InMemoryBoardStore implements BoardStore {
        private Snapshot snapshot = new Snapshot(new LinkedHashMap<>(), 1, 1);
        private int saveCount;

        @Override public Snapshot load() { return snapshot; }
        @Override public void save(Snapshot snapshot) { this.snapshot = snapshot; this.saveCount++; }
    }

    private static final class InMemoryViolationStore implements ViolationStore {
        private final Map<String, Record> records = new LinkedHashMap<>();

        @Override public Map<String, Record> load() { return new LinkedHashMap<>(records); }
        @Override public void save(Map<String, Record> records) {
            this.records.clear();
            this.records.putAll(records);
        }
    }

    private static final class InMemoryWarehouseStore implements WarehouseStore {
        private final Map<UUID, Map<Integer, ItemStack>> items = new HashMap<>();

        @Override public Map<Integer, ItemStack> load(UUID questId) {
            return new LinkedHashMap<>(items.getOrDefault(questId, Map.of()));
        }
        @Override public void save(UUID questId, Map<Integer, ItemStack> contents) {
            items.put(questId, new LinkedHashMap<>(contents));
        }
        @Override public void delete(UUID questId) { items.remove(questId); }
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
