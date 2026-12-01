package cn.miaomc.catereconomy.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** tg-bank：带幂等键的变动、插件转账、系统账户、迁移。 */
class IdempotentTest {
    private static final long U = CurrencyDef.UNLIMITED;

    @TempDir File dir;
    private SqlStorage storage;
    private final CurrencyDef coin = new CurrencyDef("coin", "coin", Collections.<String>emptyList(), "test", 0, 0, 0, "{amount}", true, true, 1, 0,
            new BigDecimal("5"), true, 0, U, false, U, U);
    private final Account alice = new Account(Account.offlineUuid("Alice"), "Alice");
    private final Account bob = new Account(Account.offlineUuid("Bob"), "Bob");
    private final Account island = new Account(UUID.nameUUIDFromBytes("tiangong:island:abc".getBytes()), "#isl-0123456789");

    @BeforeEach
    void open() throws Exception {
        storage = new SqlStorage(StorageDef.sqlite("test", new File(dir, "eco.db"), "t_"));
        storage.start();
    }

    @AfterEach
    void close() {
        storage.close();
    }

    private long balance(Account a) throws Exception {
        Long v = storage.balances(a.uuid, Collections.singletonList("coin")).get("coin");
        return v == null ? 0 : v;
    }

    private int records() throws Exception {
        return storage.work(c -> {
            try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT COUNT(*) FROM t_records")) {
                rs.next();
                return rs.getInt(1);
            }
        });
    }

    @Test
    void sameIdemTwiceOnlyOnce() throws Exception {
        Change a = storage.depositIdem(coin, alice, 500, "s", "test", "k1");
        assertTrue(a.ok());
        assertFalse(a.replayed);
        Change b = storage.depositIdem(coin, alice, 500, "s", "test", "k1");
        assertTrue(b.ok());
        assertTrue(b.replayed);
        assertEquals(500, b.amount);
        assertEquals(500, balance(alice));
        assertEquals(1, records());
        Change w1 = storage.withdrawIdem(coin, alice, 200, "s", "test", "k2");
        Change w2 = storage.withdrawIdem(coin, alice, 200, "s", "test", "k2");
        assertTrue(w1.ok() && w2.ok() && w2.replayed);
        assertEquals(300, balance(alice));
        Record r = storage.byIdem("coin", "k2");
        assertNotNull(r);
        assertEquals(Record.Type.PLUGIN_WITHDRAW, r.type);
        assertEquals("k2", r.idem);
        assertNull(storage.byIdem("coin", "nope"));
        assertNull(storage.byIdem("other", "k2"));
    }

    @Test
    void transferInsufficientChangesNothing() throws Exception {
        storage.depositIdem(coin, island, 1000, "s", "test", "seed");
        Change c = storage.transferIdem(coin, island, alice, 960, 48, "s", "bank", "t1");
        assertEquals(Change.Status.INSUFFICIENT, c.status);
        assertEquals(1000, balance(island));
        assertEquals(0, balance(alice));
        assertNull(storage.byIdem("coin", "t1"));
        // 同一个键在余额足够后可以生效（失败的调用没有留下流水）
        Change ok = storage.transferIdem(coin, island, alice, 900, 45, "s", "bank", "t1");
        assertTrue(ok.ok());
        assertEquals(55, balance(island));
        assertEquals(900, balance(alice));
        assertEquals(45, ok.fee);
        Record r = storage.byIdem("coin", "t1");
        assertEquals(Record.Type.PLUGIN_TRANSFER, r.type);
        assertEquals(island.uuid, r.uuid);
        assertEquals(alice.uuid, r.otherUuid);
        Change again = storage.transferIdem(coin, island, alice, 900, 45, "s", "bank", "t1");
        assertTrue(again.replayed);
        assertEquals(55, balance(island));
    }

    @Test
    void transferRejectsBadAmountsAndOverflow() throws Exception {
        storage.depositIdem(coin, alice, 100, "s", "t", "seed");
        assertEquals(Change.Status.ERROR, storage.transferIdem(coin, alice, bob, 0, 0, "s", "t", "z0").status);
        assertEquals(Change.Status.ERROR, storage.transferIdem(coin, alice, bob, -5, 0, "s", "t", "z1").status);
        assertEquals(Change.Status.ERROR, storage.transferIdem(coin, alice, bob, 5, -1, "s", "t", "z2").status);
        assertEquals(Change.Status.INSUFFICIENT, storage.transferIdem(coin, alice, bob, Long.MAX_VALUE, 1, "s", "t", "z3").status);
        assertEquals(Change.Status.SELF, storage.transferIdem(coin, alice, alice, 5, 0, "s", "t", "z4").status);
        assertEquals(Change.Status.ERROR, storage.depositIdem(coin, alice, -1, "s", "t", "z5").status);
        assertEquals(Change.Status.ERROR, storage.withdrawIdem(coin, alice, 0, "s", "t", "z6").status);
        assertEquals(100, balance(alice));
        assertEquals(0, balance(bob));
    }

    @Test
    void transferAllAfterConcurrentDeposit() throws Exception {
        storage.depositIdem(coin, island, 700, "s", "t", "d1");
        Change first = storage.transferAllIdem(coin, island, alice, "s", "close", "close1");
        assertTrue(first.ok());
        assertEquals(700, first.amount);
        assertEquals(0, balance(island));
        // 关岛后又有人存入：同一个键不会再转；换一个键能把余额转到 0
        storage.depositIdem(coin, island, 50, "s", "t", "d2");
        Change replay = storage.transferAllIdem(coin, island, alice, "s", "close", "close1");
        assertTrue(replay.replayed);
        assertEquals(50, balance(island));
        Change second = storage.transferAllIdem(coin, island, alice, "s", "close", "close2");
        assertEquals(50, second.amount);
        assertEquals(0, balance(island));
        assertEquals(750, balance(alice));
        Change empty = storage.transferAllIdem(coin, island, alice, "s", "close", "close3");
        assertTrue(empty.ok());
        assertEquals(0, empty.amount);
    }

    @Test
    void concurrentSameIdemAppliesOnce() throws Exception {
        // SQLite 存储只有一个线程；这里绕过 executor 直接并发调用，验证唯一索引兜底
        storage.depositIdem(coin, alice, 10_000, "s", "t", "seed");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Callable<Change>> tasks = new ArrayList<Callable<Change>>();
        for (int i = 0; i < 16; i++) tasks.add(() -> storage.transferIdem(coin, alice, bob, 1000, 50, "s", "t", "dup"));
        int applied = 0;
        for (Future<Change> f : pool.invokeAll(tasks)) {
            try {
                Change c = f.get();
                if (c.ok() && !c.replayed) applied++;
            } catch (Exception ignored) {
                // SQLite busy 也可以接受：重要的是只生效一次
            }
        }
        pool.shutdown();
        assertEquals(1, applied);
        assertEquals(10_000 - 1050, balance(alice));
        assertEquals(1000, balance(bob));
    }

    @Test
    void systemAccountsHiddenFromTop() throws Exception {
        storage.depositIdem(coin, island, 99_999, "s", "t", "a");
        storage.depositIdem(coin, alice, 10, "s", "t", "b");
        List<TopEntry> top = storage.top("coin", 10, 0);
        assertEquals(1, top.size());
        assertEquals("Alice", top.get(0).name);
        assertTrue(EconomyService.isSystemName("#isl-x"));
        assertFalse(EconomyService.isSystemName("Alice"));
    }

    @Test
    void migrationIsRepeatableOnExistingDatabase() throws Exception {
        storage.close();
        File f = new File(dir, "old.db");
        // 旧版本建的表：没有 idem 列
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + f.getAbsolutePath()); Statement s = c.createStatement()) {
            s.executeUpdate("CREATE TABLE t_records (id INTEGER PRIMARY KEY AUTOINCREMENT, time BIGINT NOT NULL, currency VARCHAR(32) NOT NULL,"
                    + " type VARCHAR(16) NOT NULL, uuid CHAR(36) NOT NULL, name VARCHAR(32) NOT NULL, other_uuid CHAR(36) NULL,"
                    + " other_name VARCHAR(32) NULL, amount BIGINT NOT NULL, fee BIGINT NOT NULL, balance_after BIGINT NOT NULL,"
                    + " other_balance_after BIGINT NOT NULL, server VARCHAR(32) NOT NULL, actor VARCHAR(32) NOT NULL)");
            s.executeUpdate("INSERT INTO t_records (time, currency, type, uuid, name, amount, fee, balance_after, other_balance_after, server, actor)"
                    + " VALUES (1, 'coin', 'GIVE', '" + alice.uuid + "', 'Alice', 5, 0, 5, 0, 's', 'op')");
            s.executeUpdate("INSERT INTO t_records (time, currency, type, uuid, name, amount, fee, balance_after, other_balance_after, server, actor)"
                    + " VALUES (2, 'coin', 'GIVE', '" + alice.uuid + "', 'Alice', 5, 0, 10, 0, 's', 'op')");
        }
        for (int i = 0; i < 3; i++) {
            SqlStorage s = new SqlStorage(StorageDef.sqlite("old", f, "t_"));
            s.start();
            s.close();
        }
        storage = new SqlStorage(StorageDef.sqlite("old", f, "t_"));
        storage.start();
        // 旧流水 idem 为 NULL，多个 NULL 不冲突；新流水照常写入
        assertTrue(storage.depositIdem(coin, bob, 1, "s", "t", "after-migrate").ok());
        assertEquals(3, records());
        List<Record> h = storage.history(alice.uuid, Arrays.asList("coin"), false, 10, 0);
        assertEquals(2, h.size());
        assertNull(h.get(0).idem);
    }

    @Test
    void plainOperationsStillWork() throws Exception {
        storage.deposit(coin, alice, 100, Record.Type.GIVE, "s", "op");
        storage.deposit(coin, alice, 100, Record.Type.GIVE, "s", "op");
        assertEquals(200, balance(alice));
        assertTrue(storage.transfer(coin, alice, bob, 50, 5, TransferRules.none(1), "s").ok());
        assertEquals(145, balance(alice));
    }
}
