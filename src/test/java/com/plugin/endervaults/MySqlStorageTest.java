package com.plugin.endervaults;

import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.junit.Assert.*;

/**
 * Needs a real database: set EV_TEST_MYSQL to host:port:database:user:password. Skipped otherwise.
 */
public class MySqlStorageTest {

    @Rule public TemporaryFolder temp = new TemporaryFolder();
    private final UUID id = UUID.randomUUID();
    private final List<MySqlStorage> opened = new ArrayList<>();
    private String[] target;
    private Proxy proxy;

    @Before
    public void setUp() throws Exception {
        String setting = System.getenv("EV_TEST_MYSQL");
        Assume.assumeNotNull(setting);
        target = setting.split(":");
        proxy = new Proxy(target[0], Integer.parseInt(target[1]));
    }

    @After
    public void tearDown() throws Exception {
        if (proxy == null) return;
        for (MySqlStorage storage : opened) storage.close();
        proxy.close();
    }

    private MySqlStorage server(String name, boolean viaProxy, int lockSeconds) {
        MySqlStorage.Config config = new MySqlStorage.Config();
        config.host = viaProxy ? "127.0.0.1" : target[0];
        config.port = viaProxy ? proxy.port() : Integer.parseInt(target[1]);
        config.database = target[2];
        config.username = target[3];
        config.password = target[4];
        config.prefix = "test_";
        config.lockSeconds = lockSeconds;
        config.waitMillis = 700;
        Logger logger = Logger.getAnonymousLogger();
        logger.setLevel(Level.OFF);
        MySqlStorage storage = new MySqlStorage(config, recovery(name), logger);
        opened.add(storage);
        return storage;
    }

    private Path recovery(String name) {
        return temp.getRoot().toPath().resolve(name);
    }

    private static List<StoredItem> items(int value) {
        return Collections.singletonList(new StoredItem(3, new byte[]{(byte) value, 1, 2}));
    }

    private void put(MySqlStorage storage, PlayerData data, int value) {
        data.setVault(2, items(value));
        storage.saveVault(data, 2);
    }

    @Test
    public void contentsFollowThePlayer() throws Exception {
        MySqlStorage a = server("a", false, 60), b = server("b", false, 60);
        PlayerData onA = a.load(id).get(), onB = b.load(id).get();
        assertTrue(a.beginEdit(onA, 2).get());
        assertFalse("open on A", b.beginEdit(onB, 2).get());
        assertTrue("other vaults stay usable", b.beginEdit(onB, 3).get());
        put(a, onA, 1);
        a.saveVault(onA, 2); // same contents again must still count as a success
        a.endEdit(onA, 2);
        assertTrue(b.beginEdit(onB, 2).get());
        assertEquals(items(1), onB.getVault(2));
        assertEquals(1, a.load(id).get().usedSlots(2));
        assertFalse("open on B", a.beginEdit(onA, 2).get());
    }

    @Test
    public void openingWaitsForTheOtherServerToFinish() throws Exception {
        MySqlStorage a = server("a", false, 60), b = server("b", false, 60);
        PlayerData onA = a.load(id).get(), onB = b.load(id).get();
        a.beginEdit(onA, 2).get();
        java.util.concurrent.CompletableFuture<Boolean> waiting = b.beginEdit(onB, 2);
        Thread.sleep(200);
        put(a, onA, 5);
        a.endEdit(onA, 2);
        assertTrue(waiting.get());
        assertEquals(items(5), onB.getVault(2));
    }

    @Test
    public void onlyOneOfManyServersGetsTheVault() throws Exception {
        List<MySqlStorage> servers = new ArrayList<>();
        for (int i = 0; i < 6; i++) servers.add(server("s" + i, false, 60));
        AtomicInteger winners = new AtomicInteger();
        List<Thread> threads = new ArrayList<>();
        for (MySqlStorage s : servers) {
            Thread t = new Thread(() -> {
                try {
                    if (s.beginEdit(s.load(id).get(), 2).get()) winners.incrementAndGet();
                } catch (Exception e) {
                    winners.addAndGet(100);
                }
            });
            threads.add(t);
            t.start();
        }
        for (Thread t : threads) t.join();
        assertEquals(1, winners.get());
    }

    @Test
    public void purchasesAndCoinsAreAtomicAcrossServers() throws Exception {
        MySqlStorage a = server("a", false, 60), b = server("b", false, 60);
        a.joined(id, "Al'ice");
        PlayerData onA = a.load(id).get(), onB = b.load(id).get();
        assertEquals(id, b.find("Al'ice").get());
        assertNull(b.find("nobody-" + id).get());
        a.setCoins(onA, 10).get();
        assertFalse(a.buyWithCoins(onA, 2, 11).get());
        java.util.concurrent.CompletableFuture<Boolean> one = a.buyWithCoins(onA, 2, 6), two = b.buyWithCoins(onB, 2, 6);
        assertTrue(one.get() ^ two.get());
        assertEquals(4, a.load(id).get().getCoins());
        assertEquals(2, onA.getUnlocked());
        a.raiseUnlocked(onA, 1).get();
        assertEquals(2, onA.getUnlocked());
        a.addCoins(onA, -100).get();
        assertEquals(0, onA.getCoins());
        a.addCoins(onA, Integer.MAX_VALUE).get();
        a.addCoins(onA, 5).get();
        assertEquals(Integer.MAX_VALUE, onA.getCoins());
    }

    @Test
    public void locksAreRenewedWhileHeldAndExpireAfterACrash() throws Exception {
        MySqlStorage a = server("a", true, 4), b = server("b", false, 60);
        PlayerData onA = a.load(id).get(), onB = b.load(id).get();
        assertTrue(a.beginEdit(onA, 2).get());
        put(a, onA, 1);
        Thread.sleep(6000);
        assertTrue(a.mayEdit(onA, 2));
        assertFalse(b.beginEdit(onB, 2).get());

        proxy.block(); // A cannot reach the database any more
        Thread.sleep(3300);
        assertFalse("A must stop before the lock runs out", a.mayEdit(onA, 2));
        Thread.sleep(2500);
        assertTrue(b.beginEdit(onB, 2).get());
        assertEquals(items(1), onB.getVault(2));
        put(b, onB, 2);

        put(a, onA, 99); // too late
        a.endEdit(onA, 2);
        proxy.unblock();
        Thread.sleep(3500);
        b.endEdit(onB, 2);
        assertTrue(b.beginEdit(onB, 2).get());
        assertEquals("newer contents win", items(2), onB.getVault(2));
        assertEquals("the loser is kept", 1, count("a", ".conflict"));
        assertEquals(0, count("a", ".dat"));
    }

    @Test
    public void changesMadeDuringAnOutageAreSentLater() throws Exception {
        MySqlStorage a = server("a", true, 60);
        PlayerData data = a.load(id).get();
        a.beginEdit(data, 2).get();
        proxy.block();
        put(a, data, 7);
        a.endEdit(data, 2);
        try {
            a.beginEdit(data, 2).get();
            fail("must not open while older changes are unsaved");
        } catch (ExecutionException expected) {
            assertEquals(1, count("a", ".dat"));
        }
        proxy.unblock();
        Thread.sleep(2500);
        assertTrue(a.beginEdit(data, 2).get());
        assertEquals(items(7), data.getVault(2));
        assertEquals(0, count("a", ".dat"));
    }

    @Test
    public void changesSurviveAShutdownDuringAnOutage() throws Exception {
        MySqlStorage a = server("a", true, 60);
        PlayerData data = a.load(id).get();
        a.beginEdit(data, 2).get();
        proxy.block();
        put(a, data, 8);
        a.endEdit(data, 2);
        long started = System.nanoTime();
        a.close();
        assertTrue("shutdown must not hang", System.nanoTime() - started < 20_000_000_000L);
        proxy.unblock();

        MySqlStorage restarted = server("a", false, 60);
        PlayerData again = restarted.load(id).get();
        assertTrue(restarted.beginEdit(again, 2).get());
        assertEquals(items(8), again.getVault(2));
        assertEquals(0, count("a", ".dat"));
    }

    @Test
    public void importNeverOverwrites() throws Exception {
        MySqlStorage a = server("a", false, 60);
        Path files = recovery("players");
        Files.createDirectories(files);
        PlayerData local = new PlayerData(id);
        local.setUnlocked(4);
        local.setVault(2, items(1));
        local.setVault(3, items(2));
        Files.write(files.resolve(id + ".dat"), local.encode());
        PlayerData data = a.load(id).get();
        a.beginEdit(data, 3).get();
        data.setVault(3, items(50));
        a.saveVault(data, 3);
        a.endEdit(data, 3);

        Logger quiet = Logger.getAnonymousLogger();
        quiet.setLevel(Level.OFF);
        List<String> messages = new ArrayList<>();
        new FileImport(files, new NameIndex(recovery("names")), a, quiet).run(messages::add);
        assertTrue(messages.get(0), messages.get(0).contains("0 players imported, 1 skipped in part"));
        assertTrue(Files.exists(files.resolve(id + ".dat")));
        assertEquals(4, a.load(id).get().getUnlocked());
        a.beginEdit(data, 2).get();
        a.beginEdit(data, 3).get();
        assertEquals(items(1), data.getVault(2));
        assertEquals(items(50), data.getVault(3));
    }

    private long count(String server, String suffix) throws Exception {
        if (!Files.exists(recovery(server))) return 0;
        try (java.util.stream.Stream<Path> files = Files.list(recovery(server))) {
            return files.filter(f -> f.toString().endsWith(suffix)).count();
        }
    }

    /** Lets a test cut the connection to the database. */
    private static final class Proxy {
        private final ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        private final List<Socket> sockets = new CopyOnWriteArrayList<>();
        private volatile boolean blocked;

        Proxy(String host, int port) throws Exception {
            Thread accept = new Thread(() -> {
                while (!server.isClosed()) {
                    try {
                        Socket in = server.accept();
                        if (blocked) {
                            in.close();
                            continue;
                        }
                        Socket out = new Socket(host, port);
                        sockets.add(in);
                        sockets.add(out);
                        pipe(in, out);
                        pipe(out, in);
                    } catch (Exception e) {
                        // closed
                    }
                }
            });
            accept.setDaemon(true);
            accept.start();
        }

        private static void pipe(Socket from, Socket to) {
            Thread thread = new Thread(() -> {
                try (InputStream in = from.getInputStream(); OutputStream out = to.getOutputStream()) {
                    byte[] buffer = new byte[8192];
                    for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
                } catch (Exception e) {
                    // closed
                }
            });
            thread.setDaemon(true);
            thread.start();
        }

        int port() {
            return server.getLocalPort();
        }

        void block() throws Exception {
            blocked = true;
            for (Socket socket : sockets) socket.close();
            sockets.clear();
        }

        void unblock() {
            blocked = false;
        }

        void close() throws Exception {
            block();
            server.close();
        }
    }
}
