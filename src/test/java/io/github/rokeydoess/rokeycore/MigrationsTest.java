package io.github.rokeydoess.rokeycore;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MigrationsTest {
    @TempDir Path plugins;
    private static final long CAP = 100_000;

    @Test
    void importsFromEssentialsWithAnExistingZeroAccountAndReportsOtherRecords() throws Exception {
        Path root = plugins.resolve("RokeyCore");
        Path userdata = Files.createDirectories(plugins.resolve("Essentials/userdata"));
        Path staged = Files.createDirectories(root.resolve("migration/essentials/userdata"));
        var empty = new EconomyApi.Account(UUID.randomUUID(), "CurrentName");
        var active = new EconomyApi.Account(UUID.randomUUID(), "Active");
        var spent = new EconomyApi.Account(UUID.randomUUID(), "Spent");
        UUID offline = UUID.randomUUID();
        UUID invalid = UUID.randomUUID();
        UUID missing = UUID.randomUUID();
        UUID stagedOnly = UUID.randomUUID();
        String legacy = "last-account-name: FormerName\nmoney: '125.75'\n";
        Path legacyFile = userdata.resolve(empty.id() + ".yml");
        Files.writeString(legacyFile, legacy);
        Files.writeString(userdata.resolve(active.id() + ".yml"), "money: 8\n");
        Files.writeString(userdata.resolve(spent.id() + ".yml"), "money: 9\n");
        Files.writeString(userdata.resolve(offline + ".yml"), "last-account-name: Offline\nmoney: 2.01\n");
        Files.writeString(userdata.resolve(invalid + ".yml"), "money: 1.00000000000000001\n");
        Files.writeString(userdata.resolve(missing + ".yml"), "last-account-name: Missing\n");
        Files.writeString(staged.resolve(stagedOnly + ".yml"), "money: 3\n");

        try (Ledger ledger = open(root.resolve("data/economy.sqlite"), root.resolve("logs"))) {
            ledger.createAccount(empty);
            ledger.createAccount(active);
            ledger.vault(active, 50, true);
            ledger.createAccount(spent);
            ledger.vault(spent, 50, true);
            ledger.vault(spent, -50, false);

            String result = Migrations.importEssentials(root, ledger, MoneyTest.MONEY, CAP, null, true, false);
            assertTrue(result.contains("Imported 2 EssentialsX accounts (1 unused RokeyCore accounts)"), result);
            assertTrue(result.contains("2 with existing activity, 1 invalid, and 1 without stored balances"), result);
            assertEquals(12575, ledger.balance(empty.id()));
            assertEquals("CurrentName", ledger.profile(empty.id()).account().name());
            assertEquals(201, ledger.balance(offline));
            assertEquals(50, ledger.balance(active.id()));
            assertEquals(0, ledger.balance(spent.id()));
            assertFalse(ledger.hasAccount(invalid));
            assertFalse(ledger.hasAccount(missing));
            assertFalse(ledger.hasAccount(stagedOnly));
            assertEquals(0, ledger.supply().discrepancies());
            assertEquals(legacy, Files.readString(legacyFile));

            try (var backups = Files.list(root.resolve("backups/manual"));
                 Ledger snapshot = open(backups.findFirst().orElseThrow(), plugins.resolve("snapshot-logs"))) {
                assertEquals(0, snapshot.balance(empty.id()));
                assertFalse(snapshot.hasAccount(offline));
            }

            String repeat = Migrations.importEssentials(root, ledger, MoneyTest.MONEY, CAP, null, true, false);
            assertTrue(repeat.contains("Imported 0 EssentialsX accounts"), repeat);
            assertTrue(repeat.contains("Skipped 2 already imported"), repeat);
            assertEquals(2, ledger.history(empty.id(), 0, 10).size());
        }
    }

    @Test
    void legacyDryRunAndApplyStillUseTheStagedCopy() throws Exception {
        Path root = plugins.resolve("RokeyCore");
        Path userdata = Files.createDirectories(plugins.resolve("Essentials/userdata"));
        Path staged = Files.createDirectories(root.resolve("migration/essentials/userdata"));
        UUID original = UUID.randomUUID();
        UUID copy = UUID.randomUUID();
        Files.writeString(userdata.resolve(original + ".yml"), "money: 200\n");
        Files.writeString(staged.resolve(copy + ".yml"), "money: 10\n");
        try (Ledger ledger = open(root.resolve("data/economy.sqlite"), root.resolve("logs"))) {
            String preview = Migrations.importEssentials(root, ledger, MoneyTest.MONEY, CAP, null, false, true);
            assertTrue(preview.contains("ready to import 1 EssentialsX accounts"), preview);
            assertFalse(ledger.hasAccount(copy));
            assertFalse(Files.exists(root.resolve("backups")));
            Migrations.importEssentials(root, ledger, MoneyTest.MONEY, CAP, null, true, true);
            assertEquals(1000, ledger.balance(copy));
            assertFalse(ledger.hasAccount(original));
        }
    }

    private static Ledger open(Path database, Path logs) throws Exception {
        return new Ledger(database, logs, MoneyTest.MONEY, CAP, 0, Logger.getAnonymousLogger());
    }
}
