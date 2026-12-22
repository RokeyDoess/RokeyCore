package io.github.rokeydoess.rokeycore;

import static io.github.rokeydoess.rokeycore.EconomyApi.Category.*;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.FileHandler;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.logging.SimpleFormatter;

final class Ledger implements EconomyApi, AutoCloseable {
    record Profile(Account account, long balance, boolean frozen, boolean payments) {}
    record Entry(UUID id, long time, UUID account, String name, long delta, long before, long after,
                 String source, Category category, String description, UUID counterpart, UUID actor,
                 UUID related, String metadata) {}
    record Totals(Map<Category, BigInteger> income, Map<Category, BigInteger> expense) {}
    record Supply(long accounts, BigInteger balance, BigInteger median, long discrepancies) {}
    record Overview(Totals totals, Supply supply, BigInteger openingBalance) {}
    record Pending(UUID id, UUID account, long copper, String type, String details, long time) {}
    record Legacy(Account account, long balance) {}
    record LegacyResult(Legacy record, LegacyStatus status) {}

    enum LegacyStatus {
        NEW, EMPTY, ALREADY_IMPORTED, CONFLICT, OVER_CAP;

        boolean eligible() { return this == NEW || this == EMPTY; }
    }

    @FunctionalInterface
    interface Query<T> { T run(Connection connection) throws SQLException; }

    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss-SSSSSSSSS")
            .withZone(ZoneOffset.UTC);
    private final Path file;
    private final Connection writer;
    private final Logger audit;
    private final Logger serverLog;
    private final FileHandler auditFile;
    private final List<Entry> afterCommit = new ArrayList<>();
    private volatile Money money;
    private long cap;
    private long starting;
    private boolean apiAvailable = true;

    Ledger(Path file, Path logs, Money money, long cap, long starting, Logger logger) throws IOException, SQLException {
        this.file = file;
        this.money = money;
        this.cap = cap;
        this.starting = starting;
        serverLog = logger;
        Files.createDirectories(file.getParent());
        Files.createDirectories(logs);
        audit = Logger.getAnonymousLogger();
        audit.setUseParentHandlers(false);
        auditFile = new FileHandler(logs.resolve("economy-%g.log").toString(), 2_000_000, 5, true);
        auditFile.setFormatter(new SimpleFormatter());
        audit.addHandler(auditFile);
        Connection connection = null;
        try {
            connection = connect();
            try (var statement = connection.createStatement()) {
                statement.execute("PRAGMA journal_mode=WAL");
                statement.execute("PRAGMA synchronous=FULL");
            }
            writer = connection;
            initialize();
        } catch (SQLException | RuntimeException e) {
            auditFile.close();
            if (connection != null) {
                try { connection.close(); } catch (SQLException close) { e.addSuppressed(close); }
            }
            throw e;
        }
    }

    private Connection connect() throws SQLException {
        Connection connection = org.sqlite.JDBC.createConnection("jdbc:sqlite:" + file.toAbsolutePath(),
                new java.util.Properties());
        try (var statement = connection.createStatement()) {
            statement.execute("PRAGMA foreign_keys=ON");
            statement.execute("PRAGMA busy_timeout=3000");
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
        return connection;
    }

    private void initialize() {
        write(connection -> {
            int version;
            try (var statement = connection.createStatement();
                 var rows = statement.executeQuery("PRAGMA user_version")) {
                version = rows.getInt(1);
            }
            if (version > 2) throw new SQLException("Database schema " + version + " is newer than supported.");
            if (version == 0) createSchema(connection);
            if (version <= 1) migrateResolutions(connection);
            return null;
        });
    }

    private static void createSchema(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("""
                CREATE TABLE accounts (
                  uuid TEXT PRIMARY KEY, name TEXT NOT NULL, balance INTEGER NOT NULL CHECK(balance >= 0),
                  frozen INTEGER NOT NULL DEFAULT 0, payments INTEGER NOT NULL DEFAULT 1
                )
                """);
            statement.execute("CREATE INDEX account_rank ON accounts(balance DESC, uuid)");
            statement.execute("CREATE INDEX account_name ON accounts(name COLLATE NOCASE)");
            statement.execute("""
                CREATE TABLE operations (
                  uuid TEXT PRIMARY KEY, time INTEGER NOT NULL, source TEXT NOT NULL, category TEXT NOT NULL,
                  description TEXT NOT NULL, actor TEXT, metadata TEXT NOT NULL, fingerprint TEXT NOT NULL,
                  reverses TEXT UNIQUE REFERENCES operations(uuid)
                )
                """);
            statement.execute("""
                CREATE TABLE ledger (
                  seq INTEGER PRIMARY KEY, operation TEXT NOT NULL REFERENCES operations(uuid),
                  account TEXT NOT NULL REFERENCES accounts(uuid), name TEXT NOT NULL, delta INTEGER NOT NULL,
                  before INTEGER NOT NULL, after INTEGER NOT NULL CHECK(after >= 0), counterpart TEXT,
                  CHECK(after = before + delta)
                )
                """);
            statement.execute("CREATE INDEX ledger_account ON ledger(account, seq DESC)");
            statement.execute("CREATE INDEX ledger_operation ON ledger(operation)");
            statement.execute("CREATE INDEX operations_time ON operations(time)");
            statement.execute("CREATE TABLE imports(uuid TEXT PRIMARY KEY REFERENCES accounts(uuid))");
            statement.execute("""
                CREATE TABLE preferences (
                  uuid TEXT NOT NULL, key TEXT NOT NULL, value INTEGER NOT NULL, PRIMARY KEY(uuid,key)
                )
                """);
            statement.execute("""
                CREATE TABLE pending (
                  uuid TEXT PRIMARY KEY REFERENCES operations(uuid), account TEXT NOT NULL REFERENCES accounts(uuid),
                  copper INTEGER NOT NULL CHECK(copper >= 0), type TEXT NOT NULL, details TEXT NOT NULL
                )
                """);
            statement.execute("CREATE INDEX pending_account ON pending(account)");
            statement.execute("""
                CREATE TABLE payment_notices (
                  operation TEXT PRIMARY KEY REFERENCES operations(uuid),
                  recipient TEXT NOT NULL REFERENCES accounts(uuid), sender TEXT NOT NULL, copper INTEGER NOT NULL
                )
                """);
            statement.execute("CREATE INDEX notices_recipient ON payment_notices(recipient)");
            statement.execute("""
                CREATE TABLE merchants (
                  uuid TEXT PRIMARY KEY, generation TEXT NOT NULL, updated INTEGER NOT NULL,
                  world TEXT NOT NULL, chunk_x INTEGER NOT NULL, chunk_z INTEGER NOT NULL
                )
                """);
            statement.execute("CREATE INDEX merchants_chunk ON merchants(world,chunk_x,chunk_z)");
            statement.execute("""
                CREATE TABLE offers (
                  merchant TEXT NOT NULL REFERENCES merchants(uuid) ON DELETE CASCADE,
                  slot INTEGER NOT NULL, offer TEXT NOT NULL, name TEXT NOT NULL, item BLOB NOT NULL,
                  bundle INTEGER NOT NULL, base INTEGER NOT NULL, price INTEGER NOT NULL,
                  initial INTEGER NOT NULL, stock INTEGER NOT NULL CHECK(stock >= 0),
                  PRIMARY KEY(merchant,slot)
                )
                """);
        }
    }

    private static void migrateResolutions(Connection connection) throws SQLException {
        try (var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE operation_resolutions (
                      operation TEXT PRIMARY KEY REFERENCES operations(uuid), time INTEGER NOT NULL,
                      actor TEXT, delivered INTEGER NOT NULL CHECK(delivered IN (0,1))
                    )
                    """);
            statement.execute("""
                    CREATE TRIGGER immutable_ledger_update BEFORE UPDATE ON ledger
                    BEGIN SELECT RAISE(ABORT, 'The economy ledger is append-only'); END
                    """);
            statement.execute("""
                    CREATE TRIGGER immutable_ledger_delete BEFORE DELETE ON ledger
                    BEGIN SELECT RAISE(ABORT, 'The economy ledger is append-only'); END
                    """);
            statement.execute("PRAGMA user_version=2");
        }
    }

    synchronized void configure(Money format, long maximum, long initial) {
        if (read(c -> scalar(c, """
                SELECT COALESCE(MAX(balance + COALESCE((SELECT SUM(copper) FROM pending WHERE account=accounts.uuid),0)), 0)
                FROM accounts
                """)) > maximum) {
            throw new IllegalArgumentException("economy.yml maximum-balance is below an existing account or reservation.");
        }
        cap = maximum;
        starting = initial;
        money = format;
    }

    synchronized long starting() { return starting; }

    synchronized <T> T write(Query<T> operation) {
        T value;
        try {
            writer.setAutoCommit(false);
            value = operation.run(writer);
            writer.commit();
        } catch (SQLException | RuntimeException failure) {
            afterCommit.clear();
            try {
                writer.rollback();
                writer.setAutoCommit(true);
            } catch (SQLException recovery) {
                failure.addSuppressed(recovery);
                try { writer.close(); } catch (SQLException close) { failure.addSuppressed(close); }
                throw new StorageError("SQLite rollback failed. Economy writes are unavailable until restart.", failure);
            }
            if (failure instanceof RuntimeException runtime) throw runtime;
            throw new StorageError("SQLite transaction failed", failure);
        }
        try {
            writer.setAutoCommit(true);
        } catch (SQLException reset) {
            serverLog.log(Level.SEVERE, "SQLite transaction committed but the connection failed to reset", reset);
            try { writer.close(); } catch (SQLException close) { reset.addSuppressed(close); }
        }
        for (Entry entry : afterCommit) {
            audit.info(() -> {
                String direction = entry.delta < 0 ? "DEBIT" : entry.delta > 0 ? "CREDIT" : "AUDIT";
                String name = entry.name.replaceAll("\\p{Cntrl}", " ");
                String source = entry.source.replaceAll("\\p{Cntrl}", " ");
                return "%s %s (%s) %s [%s/%s] %s -> %s, transaction %s".formatted(direction,
                        name, entry.account, money.plain(entry.delta), entry.category, source,
                        money.plain(entry.before), money.plain(entry.after), entry.id);
            });
        }
        afterCommit.clear();
        return value;
    }

    <T> T read(Query<T> query) {
        try (Connection connection = connect()) {
            return query.run(connection);
        } catch (SQLException e) {
            throw new StorageError("SQLite read failed", e);
        }
    }

    static PreparedStatement sql(Connection connection, String sql, Object... values) throws SQLException {
        var statement = connection.prepareStatement(sql);
        try {
            for (int i = 0; i < values.length; i++) {
                Object value = values[i];
                statement.setObject(i + 1, value instanceof UUID id ? id.toString() : value);
            }
            return statement;
        } catch (SQLException e) {
            statement.close();
            throw e;
        }
    }

    static int update(Connection connection, String sql, Object... values) throws SQLException {
        try (var statement = sql(connection, sql, values)) { return statement.executeUpdate(); }
    }

    static long scalar(Connection connection, String sql, Object... values) throws SQLException {
        try (var statement = sql(connection, sql, values); var rows = statement.executeQuery()) {
            return rows.next() ? rows.getLong(1) : 0;
        }
    }

    private static UUID uuid(String value) { return value == null ? null : UUID.fromString(value); }

    static Profile profile(Connection c, UUID id) throws SQLException {
        try (var statement = sql(c, "SELECT name,balance,frozen,payments FROM accounts WHERE uuid=?", id);
             var rows = statement.executeQuery()) {
            return rows.next() ? new Profile(new Account(id, rows.getString(1)), rows.getLong(2),
                    rows.getBoolean(3), rows.getBoolean(4)) : null;
        }
    }

    Profile profile(UUID id) { return read(c -> profile(c, id)); }

    Account account(String name) {
        return read(c -> {
            try (var statement = sql(c, """
                    SELECT uuid,name FROM accounts WHERE name=? COLLATE NOCASE OR uuid=? ORDER BY uuid LIMIT 2
                    """, name, name);
                 var rows = statement.executeQuery()) {
                if (!rows.next()) return null;
                Account account = new Account(uuid(rows.getString(1)), rows.getString(2));
                if (rows.next()) throw new IllegalArgumentException("Multiple accounts match. Use a UUID.");
                return account;
            }
        });
    }

    @Override public long balance(UUID id) {
        Profile profile = profile(id);
        return profile == null ? 0 : profile.balance;
    }

    @Override public boolean hasAccount(UUID id) { return profile(id) != null; }

    @Override public synchronized boolean createAccount(Account account) {
        if (!apiAvailable) throw new IllegalStateException("RokeyCore economy is disabled.");
        return write(c -> create(c, account));
    }

    private boolean create(Connection c, Account account) throws SQLException {
        if (update(c, "INSERT OR IGNORE INTO accounts(uuid,name,balance) VALUES(?,?,0)", account.id(), account.name()) == 0) {
            update(c, "UPDATE accounts SET name=? WHERE uuid=? AND name<>? AND ?<>''",
                    account.name(), account.id(), account.name(), account.name());
            return false;
        }
        apply(c, transaction(STARTING, "Account opened", null,
                new Movement(account, starting, null)), true, null);
        return true;
    }

    static Transaction transaction(Category category, String description, UUID actor, Movement... movements) {
        return new Transaction(UUID.randomUUID(), "RokeyCore", category, description, actor, "", List.of(movements));
    }

    synchronized void apiAvailable(boolean enabled) { apiAvailable = enabled; }

    @Override public synchronized Receipt transact(Transaction transaction) {
        if (!apiAvailable) throw new IllegalStateException("RokeyCore economy is disabled.");
        switch (transaction.category()) {
            case STARTING, MIGRATION, MERCHANT, TELEPORT, ADMIN, REVERSAL, PLAYER_PAYMENT ->
                    throw new IllegalArgumentException("Category is reserved for internal operations.");
            default -> { return write(c -> apply(c, transaction, false, null)); }
        }
    }

    void checkTaxCredit(UUID account, long copper) {
        read(c -> {
            Profile current = profile(c, account);
            long balance = current == null ? starting : current.balance;
            long reserved = scalar(c, "SELECT COALESCE(SUM(copper),0) FROM pending WHERE account=?", account);
            if ((current != null && current.frozen) || copper > cap - reserved - balance)
                throw new IllegalArgumentException("The shop tax account cannot receive this payment.");
            return null;
        });
    }

    Receipt vault(Account account, long delta, boolean deposit) {
        return write(c -> {
            if (!apiAvailable) throw new IllegalArgumentException("RokeyCore economy is disabled.");
            if (deposit) create(c, account);
            return apply(c, new Transaction(UUID.randomUUID(), "Vault", UNKNOWN_EXTERNAL,
                    "External economy request", null, "", List.of(new Movement(account, delta, null))), false, null);
        });
    }

    Receipt transfer(Account from, Account to, long amount, boolean notifyLater) {
        if (from.id().equals(to.id()) || amount <= 0) throw new IllegalArgumentException("Choose another account and a positive amount.");
        return write(c -> {
            Profile recipient = profile(c, to.id());
            if (recipient == null || !recipient.payments) throw new IllegalArgumentException("Recipient does not accept payments.");
            var receipt = apply(c, transaction(PLAYER_PAYMENT, "Player payment", from.id(),
                    new Movement(from, -amount, to.id()), new Movement(to, amount, from.id())), false, null);
            if (notifyLater) update(c, "INSERT INTO payment_notices(operation,recipient,sender,copper) VALUES(?,?,?,?)",
                    receipt.transaction(), to.id(), from.name(), amount);
            return receipt;
        });
    }

    Receipt adjust(Account account, String action, long amount, String description, UUID actor) {
        return write(c -> {
            if (action.equals("give") || action.equals("set")) create(c, account);
            Profile profile = required(c, account.id());
            long delta = switch (action) {
                case "give" -> amount;
                case "take" -> -amount;
                case "set" -> amount - profile.balance;
                case "reset" -> starting - profile.balance;
                default -> throw new IllegalArgumentException("Unknown adjustment.");
            };
            return apply(c, transaction(ADMIN, description, actor, new Movement(account, delta, null)), true, null);
        });
    }

    record Notice(String from, long copper) {}

    List<Notice> notices(UUID account) {
        return write(c -> {
            var notices = new ArrayList<Notice>();
            try (var statement = sql(c, """
                    SELECT sender,copper FROM payment_notices WHERE recipient=? ORDER BY rowid LIMIT 100
                    """, account); var rows = statement.executeQuery()) {
                while (rows.next()) notices.add(new Notice(rows.getString(1), rows.getLong(2)));
            }
            update(c, """
                    DELETE FROM payment_notices WHERE rowid IN
                    (SELECT rowid FROM payment_notices WHERE recipient=? ORDER BY rowid LIMIT 100)
                    """, account);
            return notices;
        });
    }

    boolean togglePayments(Account account) {
        return write(c -> {
            if (profile(c, account.id()) == null) create(c, account);
            update(c, "UPDATE accounts SET payments=1-payments WHERE uuid=?", account.id());
            return required(c, account.id()).payments;
        });
    }

    void freeze(Account account, boolean freeze, UUID actor) {
        write(c -> {
            required(c, account.id());
            update(c, "UPDATE accounts SET frozen=? WHERE uuid=?", freeze ? 1 : 0, account.id());
            return apply(c, transaction(ADMIN, freeze ? "Account frozen" : "Account unfrozen", actor,
                    new Movement(account, 0, null)), true, null);
        });
    }

    private static Profile required(Connection c, UUID id) throws SQLException {
        Profile profile = profile(c, id);
        if (profile == null) throw new IllegalArgumentException("Economy account does not exist.");
        return profile;
    }

    Receipt apply(Connection c, Transaction txn, boolean admin, UUID reverses) throws SQLException {
        if (txn.movements().isEmpty() || txn.movements().size() > 32 || txn.source().isBlank()
                || txn.source().length() > 100 || txn.description().length() > 512 || txn.metadata().length() > 4096) {
            throw new IllegalArgumentException("Invalid operation metadata or movement count.");
        }
        String hash = signature(txn);
        try (var statement = sql(c, "SELECT fingerprint FROM operations WHERE uuid=?", txn.id());
             var rows = statement.executeQuery()) {
            if (rows.next()) {
                if (!hash.equals(rows.getString(1))) throw new IllegalArgumentException("Transaction identifier already used.");
                return new Receipt(txn.id(), entries(c, " WHERE o.uuid=? ORDER BY l.seq", txn.id()).stream()
                        .map(Entry::after).toList(), true);
            }
        }
        long time = System.currentTimeMillis();
        update(c, """
                INSERT INTO operations(uuid,time,source,category,description,actor,metadata,fingerprint,reverses)
                VALUES(?,?,?,?,?,?,?,?,?)
                """, txn.id(), time, txn.source(), txn.category().name(), txn.description(), txn.actor(),
                txn.metadata(), hash, reverses);
        List<Long> balances = new ArrayList<>();
        for (Movement movement : txn.movements()) {
            UUID id = movement.account().id();
            long delta = movement.delta();
            if (delta < -Money.LIMIT || delta > Money.LIMIT) throw new IllegalArgumentException("Amount out of range.");
            Profile current = required(c, id);
            if (!admin && current.frozen) throw new IllegalArgumentException("Account is frozen.");
            long next = current.balance + delta;
            long reserved = scalar(c, "SELECT COALESCE(SUM(copper),0) FROM pending WHERE account=?", id);
            if (next < 0) throw new IllegalArgumentException("Insufficient funds.");
            if (next > cap - reserved) throw new IllegalArgumentException("Balance limit exceeded.");
            String name = movement.account().name().isBlank() ? current.account.name() : movement.account().name();
            update(c, "UPDATE accounts SET balance=?,name=? WHERE uuid=?", next, name, id);
            update(c, """
                    INSERT INTO ledger(operation,account,name,delta,before,after,counterpart) VALUES(?,?,?,?,?,?,?)
                    """, txn.id(), id, name, delta, current.balance, next, movement.counterparty());
            afterCommit.add(new Entry(txn.id(), time, id, name, delta, current.balance, next, txn.source(),
                    txn.category(), txn.description(), movement.counterparty(), txn.actor(), reverses, txn.metadata()));
            balances.add(next);
        }
        return new Receipt(txn.id(), balances, false);
    }

    private static String signature(Transaction txn) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digestPart(digest, txn.source());
            digestPart(digest, txn.category());
            digestPart(digest, txn.description());
            digestPart(digest, txn.actor());
            digestPart(digest, txn.metadata());
            for (Movement movement : txn.movements()) {
                digestPart(digest, movement.account().id());
                digestPart(digest, movement.delta());
                digestPart(digest, movement.counterparty());
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void digestPart(MessageDigest digest, Object part) {
        byte[] data = String.valueOf(part).getBytes(StandardCharsets.UTF_8);
        digest.update(java.nio.ByteBuffer.allocate(4).putInt(data.length).array());
        digest.update(data);
    }

    Receipt reverse(UUID id, UUID actor) {
        return write(c -> {
            List<Entry> original = entries(c, " WHERE o.uuid=? ORDER BY l.seq DESC", id);
            if (original.isEmpty()) throw new IllegalArgumentException("Transaction does not exist.");
            if (!List.of(ADMIN, PLAYER_PAYMENT).contains(original.getFirst().category)
                    || original.stream().allMatch(e -> e.delta == 0)) {
                throw new IllegalArgumentException("Only monetary administrative adjustments and player payments can be reversed.");
            }
            return reverse(c, id, actor, original, "Reversed " + id);
        });
    }

    private Receipt reverse(Connection c, UUID id, UUID actor, List<Entry> original, String reason) throws SQLException {
        if (scalar(c, "SELECT COUNT(*) FROM operations WHERE reverses=?", id) != 0)
            throw new IllegalArgumentException("Transaction was already reversed.");
        List<Movement> movements = original.stream().map(e -> new Movement(new Account(e.account, ""),
                -e.delta, e.counterpart)).toList();
        return apply(c, new Transaction(UUID.randomUUID(), "RokeyCore", REVERSAL, reason, actor,
                original.getFirst().category.name(), movements), true, id);
    }

    void reserve(Connection c, UUID id, Account account, long copper, Category category, String details) throws SQLException {
        apply(c, new Transaction(id, "RokeyCore", category, details, account.id(), details,
                List.of(new Movement(account, -copper, null))), false, null);
        update(c, "INSERT INTO pending(uuid,account,copper,type,details) VALUES(?,?,?,?,?)", id, account.id(), copper,
                category.name(), details);
    }

    void resolve(Connection c, UUID id, boolean delivered, UUID actor) throws SQLException {
        if (update(c, "DELETE FROM pending WHERE uuid=?", id) != 1)
            throw new IllegalArgumentException("Pending operation does not exist.");
        update(c, "INSERT INTO operation_resolutions(operation,time,actor,delivered) VALUES(?,?,?,?)",
                id, System.currentTimeMillis(), actor, delivered ? 1 : 0);
        if (!delivered) reverse(c, id, actor, entries(c, " WHERE o.uuid=? ORDER BY l.seq DESC", id),
                "Compensated " + id);
    }

    List<Pending> pending() {
        return read(c -> {
            var result = new ArrayList<Pending>();
            try (var statement = sql(c, """
                    SELECT p.uuid,p.account,p.copper,p.type,p.details,o.time FROM pending p
                    JOIN operations o ON o.uuid=p.uuid ORDER BY o.time LIMIT 100
                    """); var rows = statement.executeQuery()) {
                while (rows.next()) result.add(new Pending(uuid(rows.getString(1)), uuid(rows.getString(2)),
                        rows.getLong(3), rows.getString(4), rows.getString(5), rows.getLong(6)));
            }
            return result;
        });
    }

    long preference(UUID account, String key) {
        return read(c -> preference(c, account, key));
    }

    static long preference(Connection c, UUID account, String key) throws SQLException {
        return scalar(c, "SELECT value FROM preferences WHERE uuid=? AND key=?", account, key);
    }

    static void preference(Connection c, UUID account, String key, long value) throws SQLException {
        update(c, """
                INSERT INTO preferences(uuid,key,value) VALUES(?,?,?)
                ON CONFLICT(uuid,key) DO UPDATE SET value=excluded.value
                """, account, key, value);
    }

    long toggle(UUID account, String key) {
        return write(c -> {
            long value = preference(c, account, key) == 0 ? 1 : 0;
            preference(c, account, key, value);
            return value;
        });
    }

    List<Profile> leaderboard(int offset, int limit, List<String> hiddenAccounts) {
        var excluded = new java.util.LinkedHashSet<String>();
        for (String account : hiddenAccounts) {
            String name = account.startsWith("[") && account.endsWith("]")
                    ? account.substring(1, account.length() - 1) : account;
            excluded.add(name);
            // QuickShop uses an offline UUID for virtual accounts such as [tax], even if Vault has no cached name.
            excluded.add(UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8)).toString());
        }
        var parameters = new ArrayList<>();
        String where = "";
        if (!excluded.isEmpty()) {
            String markers = String.join(",", java.util.Collections.nCopies(excluded.size(), "?"));
            where = " WHERE name COLLATE NOCASE NOT IN (" + markers + ") AND uuid COLLATE NOCASE NOT IN (" + markers + ")";
            parameters.addAll(excluded);
            parameters.addAll(excluded);
        }
        parameters.add(limit);
        parameters.add(offset);
        String query = "SELECT uuid,name,balance,frozen,payments FROM accounts" + where + " ORDER BY balance DESC,uuid LIMIT ? OFFSET ?";
        return read(c -> {
            var result = new ArrayList<Profile>();
            try (var statement = sql(c, query, parameters.toArray()); var rows = statement.executeQuery()) {
                while (rows.next()) result.add(new Profile(new Account(uuid(rows.getString(1)), rows.getString(2)),
                        rows.getLong(3), rows.getBoolean(4), rows.getBoolean(5)));
            }
            return result;
        });
    }

    private static final String ENTRY_QUERY = """
            SELECT o.uuid,o.time,l.account,l.name,l.delta,l.before,l.after,o.source,o.category,o.description,
                   l.counterpart,o.actor,o.reverses,o.metadata
            FROM ledger l JOIN operations o ON o.uuid=l.operation
            """;

    private static Entry entry(java.sql.ResultSet r) throws SQLException {
        return new Entry(uuid(r.getString(1)), r.getLong(2), uuid(r.getString(3)), r.getString(4),
                r.getLong(5), r.getLong(6), r.getLong(7), r.getString(8), Category.valueOf(r.getString(9)),
                r.getString(10), uuid(r.getString(11)), uuid(r.getString(12)), uuid(r.getString(13)), r.getString(14));
    }

    private static List<Entry> entries(Connection c, String suffix, Object... params) throws SQLException {
        var result = new ArrayList<Entry>();
        try (var statement = sql(c, ENTRY_QUERY + suffix, params); var rows = statement.executeQuery()) {
            while (rows.next()) result.add(entry(rows));
        }
        return result;
    }

    List<Entry> history(UUID id, int offset, int limit) {
        return read(c -> entries(c, " WHERE l.account=? ORDER BY l.seq DESC LIMIT ? OFFSET ?", id, limit, offset));
    }

    List<Entry> entries(UUID id) { return read(c -> entries(c, " WHERE o.uuid=? ORDER BY l.seq", id)); }

    Totals totals(UUID account, long since) {
        return read(c -> totals(c, account, since));
    }

    private static Totals totals(Connection c, UUID account, long since) throws SQLException {
        var income = new EnumMap<Category, BigInteger>(Category.class);
        var expense = new EnumMap<Category, BigInteger>(Category.class);
        String filter = account == null ? "" : " AND l.account=?";
        Object[] args = account == null ? new Object[]{since} : new Object[]{since, account};
        try (var statement = sql(c, """
                SELECT o.category,l.delta,o.metadata FROM ledger l JOIN operations o ON l.operation=o.uuid
                WHERE o.time>=? AND l.delta<>0 AND NOT EXISTS(SELECT 1 FROM pending p WHERE p.uuid=o.uuid)
                """ + filter, args); var rows = statement.executeQuery()) {
            while (rows.next()) {
                BigInteger delta = BigInteger.valueOf(rows.getLong(2));
                Category category = Category.valueOf(rows.getString(1));
                if (account == null && category == REVERSAL) {
                    category = Category.valueOf(rows.getString(3));
                }
                (delta.signum() > 0 ? income : expense).merge(category, delta.abs(), BigInteger::add);
            }
        }
        return new Totals(Map.copyOf(income), Map.copyOf(expense));
    }

    Supply supply() { return read(c -> {
        c.setAutoCommit(false);
        var result = supply(c);
        c.commit();
        return result;
    }); }

    private static Supply supply(Connection c) throws SQLException {
        long count = scalar(c, "SELECT COUNT(*) FROM accounts");
        BigInteger total = BigInteger.ZERO;
        BigInteger median = BigInteger.ZERO;
        long position = 0;
        try (var statement = sql(c, "SELECT balance FROM accounts ORDER BY balance DESC,uuid");
             var rows = statement.executeQuery()) {
            while (rows.next()) {
                BigInteger value = BigInteger.valueOf(rows.getLong(1));
                total = total.add(value);
                if (position == (count - 1) / 2 || position == count / 2) median = median.add(value);
                position++;
            }
        }
        long discrepancies = scalar(c, """
                WITH movements AS (
                  SELECT account, before, LAG(after,1,0) OVER(PARTITION BY account ORDER BY seq) AS prior
                  FROM ledger
                )
                SELECT (SELECT COUNT(*) FROM movements WHERE before<>prior)
                  + (SELECT COUNT(*) FROM accounts a WHERE a.balance<>COALESCE(
                     (SELECT l.after FROM ledger l WHERE l.account=a.uuid ORDER BY l.seq DESC LIMIT 1),0))
                """);
        return new Supply(count, total, count % 2 == 0 ? median.divide(BigInteger.TWO) : median, discrepancies);
    }

    Overview overview(long since) {
        return read(c -> {
            c.setAutoCommit(false);
            Supply current = supply(c);
            BigInteger opening = BigInteger.ZERO;
            if (since != 0) {
                try (var statement = sql(c, """
                        SELECT l.delta FROM operations o JOIN ledger l ON l.operation=o.uuid WHERE o.time<?
                        """, since); var rows = statement.executeQuery()) {
                    while (rows.next()) opening = opening.add(BigInteger.valueOf(rows.getLong(1)));
                }
            }
            var result = new Overview(totals(c, null, since), current, opening);
            c.commit();
            return result;
        });
    }

    String health() {
        return read(c -> {
            try (var statement = sql(c, "PRAGMA quick_check(1)"); var rows = statement.executeQuery()) {
                return rows.next() ? rows.getString(1) : "SQLite health check returned no result";
            }
        });
    }

    FileBackup backup(Path directory, int retention) throws IOException {
        Files.createDirectories(directory);
        Path target = directory.resolve("economy-" + FILE_TIME.format(Instant.now()) + "-" + UUID.randomUUID() + ".sqlite");
        read(c -> {
            try (var statement = sql(c, "VACUUM INTO ?", target.toString())) { statement.execute(); }
            return null;
        });
        if (retention > 0) {
            try (var paths = Files.list(directory)) {
                for (Path old : paths.filter(p -> p.getFileName().toString().startsWith("economy-"))
                        .filter(p -> p.getFileName().toString().endsWith(".sqlite"))
                        .sorted(java.util.Comparator.reverseOrder()).skip(retention).toList()) {
                    try { Files.delete(old); }
                    catch (IOException e) { serverLog.log(Level.WARNING, "Could not rotate an economy backup", e); }
                }
            }
        }
        return new FileBackup(target);
    }

    record FileBackup(Path path) {}

    List<LegacyResult> previewLegacy(List<Legacy> records, long maximum) {
        return read(c -> {
            var results = new ArrayList<LegacyResult>();
            for (Legacy record : records)
                results.add(new LegacyResult(record, legacyStatus(c, record, maximum)));
            return results;
        });
    }

    List<LegacyResult> importLegacy(List<Legacy> records, UUID actor) {
        return write(c -> {
            if (!apiAvailable) throw new IllegalArgumentException("RokeyCore economy is disabled.");
            var results = new ArrayList<LegacyResult>();
            for (Legacy record : records) {
                LegacyStatus status = legacyStatus(c, record, cap);
                results.add(new LegacyResult(record, status));
                if (!status.eligible()) continue;
                Account account = record.account;
                if (status == LegacyStatus.NEW) {
                    update(c, "INSERT INTO accounts(uuid,name,balance) VALUES(?,?,0)", account.id(), account.name());
                } else {
                    Account existing = required(c, account.id()).account;
                    if (!existing.name().isBlank()) account = existing;
                }
                apply(c, transaction(MIGRATION, "EssentialsX balance import", actor,
                        new Movement(account, record.balance, null)), true, null);
                update(c, "INSERT INTO imports(uuid) VALUES(?)", account.id());
            }
            return results;
        });
    }

    private static LegacyStatus legacyStatus(Connection c, Legacy record, long maximum) throws SQLException {
        UUID id = record.account.id();
        if (scalar(c, "SELECT EXISTS(SELECT 1 FROM imports WHERE uuid=?)", id) != 0)
            return LegacyStatus.ALREADY_IMPORTED;
        if (record.balance < 0 || record.balance > maximum) return LegacyStatus.OVER_CAP;
        Profile profile = profile(c, id);
        if (profile == null) return LegacyStatus.NEW;
        if (profile.balance != 0 || profile.frozen) return LegacyStatus.CONFLICT;
        long activity = scalar(c, """
                SELECT EXISTS(SELECT 1 FROM ledger l JOIN operations o ON o.uuid=l.operation
                    WHERE l.account=? AND (o.category<>'STARTING' OR l.delta<>0))
                """, id);
        return activity == 0 ? LegacyStatus.EMPTY : LegacyStatus.CONFLICT;
    }

    void export(Path target, Money format) throws IOException {
        try (var output = Files.newBufferedWriter(target, java.nio.file.StandardOpenOption.CREATE_NEW);
             var c = connect(); var statement = sql(c, ENTRY_QUERY + " ORDER BY l.seq");
             var rows = statement.executeQuery()) {
            output.write("operation,timestamp_utc,account,name,delta_copper,display,before_copper,after_copper,"
                    + "source,category,description,counterparty,actor,reverses,metadata\n");
            while (rows.next()) {
                Entry e = entry(rows);
                Object[] fields = {e.id, Instant.ofEpochMilli(e.time), e.account, e.name, e.delta, format.plain(e.delta),
                        e.before, e.after, e.source, e.category, e.description, e.counterpart, e.actor, e.related, e.metadata};
                for (int i = 0; i < fields.length; i++) {
                    if (i != 0) output.write(',');
                    String value = fields[i] == null ? "" : fields[i].toString();
                    if (fields[i] instanceof String && !value.isEmpty() && "=+-@\t\r".indexOf(value.charAt(0)) >= 0)
                        value = "'" + value;
                    output.write("\"" + value.replace("\"", "\"\"") + "\"");
                }
                output.newLine();
            }
        } catch (SQLException e) {
            throw new IOException("Could not export SQLite ledger", e);
        }
    }

    @Override public synchronized void close() {
        try { writer.close(); }
        catch (SQLException e) { serverLog.log(Level.SEVERE, "Could not close economy database", e); }
        finally { auditFile.close(); }
    }

    static final class StorageError extends RuntimeException {
        StorageError(String message, Throwable cause) { super(message, cause); }
    }
}
