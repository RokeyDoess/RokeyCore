package io.github.rokeydoess.rokeycore;

import java.util.List;
import java.util.UUID;

/** Registered as a Bukkit service while the economy module is active. Amounts are integer copper. */
public interface EconomyApi {
    enum Category {
        STARTING, MIGRATION, PLAYER_PAYMENT, MERCHANT, TELEPORT, ADMIN, REVERSAL,
        UNKNOWN_EXTERNAL, JOBS, SHOP_PURCHASE, SHOP_SALE, EXTERNAL
    }

    record Account(UUID id, String name) {
        public Account {
            java.util.Objects.requireNonNull(id, "Account UUID");
            if (name == null) name = "";
        }
    }

    record Movement(Account account, long delta, UUID counterparty) {}

    /**
     * Caller-assigned operation identifier. Supply the same identifier and content on retry.
     * Descriptions and metadata become permanent ledger data and must exclude secrets.
     */
    record Transaction(UUID id, String source, Category category, String description, UUID actor,
                       String metadata, List<Movement> movements) {
        public Transaction {
            java.util.Objects.requireNonNull(id, "Transaction identifier");
            java.util.Objects.requireNonNull(category, "Category");
            source = java.util.Objects.requireNonNullElse(source, "");
            description = java.util.Objects.requireNonNullElse(description, "");
            metadata = java.util.Objects.requireNonNullElse(metadata, "");
            movements = List.copyOf(movements);
        }
    }

    record Receipt(UUID transaction, List<Long> resultingBalances, boolean replayed) {
        public Receipt { resultingBalances = List.copyOf(resultingBalances); }
    }

    long balance(UUID account);

    boolean hasAccount(UUID account);

    boolean createAccount(Account account);

    /** Commits all movements together. Throws IllegalArgumentException for declined operations. */
    Receipt transact(Transaction transaction);
}
