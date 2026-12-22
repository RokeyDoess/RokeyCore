package io.github.rokeydoess.rokeycore;

import static io.github.rokeydoess.rokeycore.EconomyApi.Category.*;
import static org.junit.jupiter.api.Assertions.*;

import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LedgerTest {
    @TempDir Path dir;
    private final EconomyApi.Account alice = account("Alice");
    private final EconomyApi.Account bob = account("Bob");
    private final EconomyApi.Account carol = account("Carol");

    private Ledger open(Path database) throws Exception {
        return new Ledger(database, dir.resolve("logs"), MoneyTest.MONEY, 100_000, 500, Logger.getAnonymousLogger());
    }

    private Ledger open() throws Exception { return open(dir.resolve("data/economy.sqlite")); }

    private static EconomyApi.Account account(String name) { return new EconomyApi.Account(UUID.randomUUID(), name); }

    @Test
    void shopTaxChecksStartingBalanceFreezeAndRefundRoomWithoutWriting() throws Exception {
        try (Ledger ledger = open()) {
            ledger.checkTaxCredit(alice.id(), 99_500);
            assertThrows(IllegalArgumentException.class, () -> ledger.checkTaxCredit(alice.id(), 99_501));
            assertFalse(ledger.hasAccount(alice.id()));
            ledger.createAccount(alice);
            ledger.freeze(alice, true, null);
            assertThrows(IllegalArgumentException.class, () -> ledger.checkTaxCredit(alice.id(), 1));
            ledger.freeze(alice, false, null);
            ledger.write(c -> {
                ledger.reserve(c, UUID.randomUUID(), alice, 100, TELEPORT, "travel");
                return null;
            });
            assertThrows(IllegalArgumentException.class, () -> ledger.checkTaxCredit(alice.id(), 99_501));
            ledger.checkTaxCredit(alice.id(), 99_500);
            assertEquals(400, ledger.balance(alice.id()));
        }
    }

    @Test
    void createsOfflineAccountsOnlyOnceAndPersistsPreferences() throws Exception {
        try (Ledger ledger = open()) {
            assertFalse(ledger.hasAccount(alice.id()));
            assertTrue(ledger.createAccount(alice));
            assertFalse(ledger.createAccount(new EconomyApi.Account(alice.id(), "NewName")));
            assertEquals(500, ledger.balance(alice.id()));
            assertEquals(1, ledger.history(alice.id(), 0, 10).size());
            assertFalse(ledger.togglePayments(alice));
            assertEquals(alice.id(), ledger.account("newname").id());
            ledger.toggle(alice.id(), "tp-disabled");
        }
        try (Ledger ledger = open()) {
            assertEquals(500, ledger.balance(alice.id()));
            assertFalse(ledger.profile(alice.id()).payments());
            assertEquals(1, ledger.preference(alice.id(), "tp-disabled"));
            assertEquals("ok", ledger.health());
        }
    }

    @Test
    void transferIsLinkedAndAtomicAndCanBeReversedOnlyOnce() throws Exception {
        try (Ledger ledger = open()) {
            ledger.createAccount(alice);
            ledger.createAccount(bob);
            assertThrows(IllegalArgumentException.class, () -> ledger.transfer(alice, bob, 501, false));
            var receipt = ledger.transfer(alice, bob, 123, true);
            assertEquals(List.of(377L, 623L), receipt.resultingBalances());
            var entries = ledger.entries(receipt.transaction());
            assertEquals(2, entries.size());
            assertEquals(bob.id(), entries.getFirst().counterpart());
            assertEquals(PLAYER_PAYMENT, entries.getFirst().category());
            assertEquals(List.of(new Ledger.Notice("Alice", 123)), ledger.notices(bob.id()));
            assertTrue(ledger.notices(bob.id()).isEmpty());
            var reversal = ledger.reverse(receipt.transaction(), null);
            assertEquals(500, ledger.balance(alice.id()));
            assertEquals(500, ledger.balance(bob.id()));
            assertEquals(receipt.transaction(), ledger.entries(reversal.transaction()).getFirst().related());
            assertThrows(IllegalArgumentException.class, () -> ledger.reverse(receipt.transaction(), null));
            assertEquals(BigInteger.valueOf(1000), ledger.supply().balance());
            assertEquals(0, ledger.supply().discrepancies());
        }
    }

    @Test
    void declinedSecondMovementRollsBackTheFirst() throws Exception {
        try (Ledger ledger = open()) {
            ledger.createAccount(alice);
            ledger.adjust(bob, "set", 100_000, "Balance cap", null);
            assertThrows(IllegalArgumentException.class, () -> ledger.transfer(alice, bob, 1, false));
            assertEquals(500, ledger.balance(alice.id()));
            assertEquals(100_000, ledger.balance(bob.id()));
            assertEquals(1, ledger.history(alice.id(), 0, 10).size());
            ledger.freeze(alice, true, null);
            assertThrows(IllegalArgumentException.class, () -> ledger.vault(alice, 1, true));
            ledger.adjust(alice, "give", 5, "Authorized frozen account adjustment", UUID.randomUUID());
            assertEquals(505, ledger.balance(alice.id()));
            ledger.freeze(alice, false, null);
            assertEquals(List.of(504L), ledger.vault(alice, -1, false).resultingBalances());
        }
    }

    @Test
    void externalIdempotencyAndConcurrentUpdates() throws Exception {
        try (Ledger ledger = open(); var tasks = Executors.newFixedThreadPool(8)) {
            ledger.createAccount(alice);
            var id = UUID.randomUUID();
            var transaction = new EconomyApi.Transaction(id, "Jobs", JOBS, "Copper payout", null,
                    "payout-id=test", List.of(new EconomyApi.Movement(alice, 5, null)));
            assertFalse(ledger.transact(transaction).replayed());
            assertTrue(ledger.transact(transaction).replayed());
            assertThrows(IllegalArgumentException.class, () -> ledger.transact(new EconomyApi.Transaction(
                    id, "Jobs", JOBS, "Changed", null, "", transaction.movements())));
            List<Callable<Long>> work = new ArrayList<>();
            for (int i = 0; i < 60; i++)
                work.add(() -> ledger.vault(alice, 1, true).resultingBalances().getFirst());
            for (var result : tasks.invokeAll(work)) assertNotNull(result.get());
            assertEquals(565, ledger.balance(alice.id()));
            assertEquals(BigInteger.valueOf(60), ledger.totals(alice.id(), 0).income().get(UNKNOWN_EXTERNAL));
            assertEquals(BigInteger.valueOf(5), ledger.totals(alice.id(), 0).income().get(JOBS));
            assertEquals(62, ledger.history(alice.id(), 0, 100).size());
        }
    }

    @Test
    void reservesRefundCapacityAndRecoversAcrossRestart() throws Exception {
        UUID id = UUID.randomUUID();
        try (Ledger ledger = open()) {
            ledger.adjust(alice, "set", 100_000, "Cap", null);
            ledger.write(c -> { ledger.reserve(c, id, alice, 50, TELEPORT, "Test teleport"); return null; });
            assertEquals(99_950, ledger.balance(alice.id()));
            assertThrows(IllegalArgumentException.class, () -> ledger.vault(alice, 1, true));
            assertThrows(IllegalArgumentException.class, () -> ledger.reverse(id, null));
        }
        try (Ledger ledger = open()) {
            assertEquals(id, ledger.pending().getFirst().id());
            ledger.write(c -> { ledger.resolve(c, id, false, null); return null; });
            assertEquals(100_000, ledger.balance(alice.id()));
            assertTrue(ledger.pending().isEmpty());
            assertThrows(IllegalArgumentException.class, () ->
                    ledger.write(c -> { ledger.resolve(c, id, false, null); return null; }));
        }
    }

    @Test
    void migrationSkipsDuplicatesAndSnapshotContainsCommittedWalTransactions() throws Exception {
        Path snapshot;
        try (Ledger ledger = open()) {
            assertEquals(Ledger.LegacyStatus.NEW,
                    ledger.importLegacy(List.of(new Ledger.Legacy(alice, 12575)), null).getFirst().status());
            var results = ledger.importLegacy(List.of(new Ledger.Legacy(bob, 1), new Ledger.Legacy(alice, 100)), null);
            assertEquals(List.of(Ledger.LegacyStatus.NEW, Ledger.LegacyStatus.ALREADY_IMPORTED),
                    results.stream().map(Ledger.LegacyResult::status).toList());
            assertEquals(1, ledger.balance(bob.id()));
            assertEquals(12575, ledger.balance(alice.id()));
            assertEquals(MIGRATION, ledger.history(alice.id(), 0, 10).getFirst().category());
            snapshot = ledger.backup(dir.resolve("backups"), 0).path();
            ledger.createAccount(carol);
            for (int i = 0; i < 4; i++) ledger.backup(dir.resolve("automatic"), 2);
        }
        try (Ledger backup = open(snapshot)) {
            assertEquals(12575, backup.balance(alice.id()));
            assertEquals(1, backup.balance(bob.id()));
            assertFalse(backup.hasAccount(carol.id()));
            assertEquals("ok", backup.health());
        }
        try (var files = Files.list(dir.resolve("automatic"))) { assertEquals(2, files.count()); }
    }

    @Test
    void upgradesVersionOneAndProtectsLedgerRows() throws Exception {
        Path database = dir.resolve("data/economy.sqlite");
        try (Ledger ledger = open(database)) {
            ledger.createAccount(alice);
            ledger.write(c -> {
                Ledger.update(c, "DROP TRIGGER immutable_ledger_update");
                Ledger.update(c, "DROP TRIGGER immutable_ledger_delete");
                Ledger.update(c, "DROP TABLE operation_resolutions");
                Ledger.update(c, "PRAGMA user_version=1");
                return null;
            });
        }
        try (Ledger ledger = open(database)) {
            assertEquals(500, ledger.balance(alice.id()));
            assertEquals(2L, ledger.read(c -> Ledger.scalar(c, "PRAGMA user_version")).longValue());
            assertThrows(Ledger.StorageError.class, () -> ledger.write(c -> Ledger.update(c, "DELETE FROM ledger")));
            assertEquals(1, ledger.history(alice.id(), 0, 10).size());
        }
    }

    @Test
    void invalidDatabaseIsPreserved() throws Exception {
        Path database = dir.resolve("invalid.sqlite");
        Files.writeString(database, "invalid database contents");
        assertThrows(Exception.class, () -> open(database));
        assertEquals("invalid database contents", Files.readString(database));
    }

    @Test
    void readsDeterministicRankAndExportsRawCopper() throws Exception {
        try (Ledger ledger = open()) {
            ledger.createAccount(alice);
            ledger.createAccount(bob);
            ledger.adjust(carol, "set", 1000, "=external formula", null);
            var rank = ledger.leaderboard(0, 3, List.of());
            assertEquals(carol.id(), rank.getFirst().account().id());
            var ids = java.util.stream.Stream.of(alice.id().toString(), bob.id().toString()).sorted().toList();
            assertEquals(ids, rank.subList(1, 3).stream().map(row -> row.account().id().toString()).toList());
            var export = dir.resolve("ledger.csv");
            ledger.export(export, MoneyTest.MONEY);
            assertTrue(Files.readString(export).contains("delta_copper"));
            assertTrue(Files.readString(export).contains("'=external formula"));
        }
    }

    @Test
    void hidesTaxAccountsBeforeRankingAndPagination() throws Exception {
        UUID virtualTax = UUID.nameUUIDFromBytes("OfflinePlayer:tax".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var namedTax = account("TaX");
        var unnamedTax = new EconomyApi.Account(virtualTax, "");
        try (Ledger ledger = open()) {
            ledger.adjust(namedTax, "set", 5_000, "Tax", null);
            ledger.adjust(unnamedTax, "set", 4_000, "Tax", null);
            ledger.adjust(alice, "set", 3_000, "Player", null);
            ledger.adjust(bob, "set", 2_000, "Player", null);
            assertEquals(alice.id(), ledger.leaderboard(0, 1, List.of("tax")).getFirst().account().id());
            assertEquals(bob.id(), ledger.leaderboard(1, 1, List.of("[tax]")).getFirst().account().id());
            assertEquals(namedTax.id(), ledger.leaderboard(0, 1, List.of()).getFirst().account().id());
            assertEquals(virtualTax, ledger.leaderboard(0, 1, List.of(namedTax.id().toString())).getFirst().account().id());
            assertEquals(5_000, ledger.balance(namedTax.id()));
            assertEquals(4, ledger.supply().accounts());
        }
    }
}
