package dev.linqfy.bigCasares.modules.shop;

import dev.linqfy.bigCasares.module.runtime.AsyncPersistence;
import dev.linqfy.bigCasares.module.runtime.PlayerDataCheckpoint;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Durable YAML write-ahead journal for in-flight shop transactions ({@code data/shop-transactions.yml}).
 */
public final class ShopTransactionStore {

    private final Path file;
    private final Logger logger;
    private final Map<UUID, ShopTransaction> transactions = new LinkedHashMap<>();
    private boolean storageFaulted;

    public ShopTransactionStore(Path file, Logger logger) {
        this.file = Objects.requireNonNull(file, "file");
        this.logger = Objects.requireNonNull(logger, "logger");
        load();
    }

    public boolean storageFaulted() {
        return storageFaulted;
    }

    public Optional<ShopTransaction> find(UUID playerId) {
        return Optional.ofNullable(transactions.get(playerId));
    }

    public List<ShopTransaction> all() {
        return List.copyOf(transactions.values());
    }

    public void put(ShopTransaction tx) {
        transactions.put(tx.playerId(), tx);
    }

    public ShopTransaction remove(UUID playerId) {
        return transactions.remove(playerId);
    }

    public void saveRequired(AsyncPersistence persistence) {
        if (storageFaulted) {
            throw new IllegalStateException("La tienda está bloqueada por un error de guardado.");
        }
        try {
            saveAsync(persistence).join();
        } catch (RuntimeException failure) {
            storageFaulted = true;
            throw new IllegalStateException("Could not save shop transactions", failure);
        }
    }

    public CompletableFuture<Void> saveAsync(AsyncPersistence persistence) {
        if (storageFaulted) {
            return CompletableFuture.failedFuture(
                new IllegalStateException("La tienda está bloqueada por un error de guardado."));
        }
        String content = serialize();
        return persistence.run("shop-transactions", () -> writeDurable(content));
    }

    void markStorageFaulted() {
        storageFaulted = true;
    }

    private void load() {
        transactions.clear();
        storageFaulted = false;
        if (!Files.isRegularFile(file)) {
            return;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException | InvalidConfigurationException | RuntimeException failure) {
            storageFaulted = true;
            logger.log(Level.SEVERE, "[Shop] Could not load shop-transactions.yml; shop disabled until restart.", failure);
            return;
        }
        ConfigurationSection section = yaml.getConfigurationSection("transactions");
        if (section == null) {
            return;
        }
        boolean needsResave = false;
        for (String key : section.getKeys(false)) {
            ConfigurationSection entry = section.getConfigurationSection(key);
            try {
                if (entry == null) {
                    throw new IllegalArgumentException("Missing section for shop transaction " + key);
                }
                UUID playerId = UUID.fromString(key);
                ShopTransaction.Phase phase = ShopTransaction.Phase.valueOf(entry.getString("phase", ""));
                if (phase == ShopTransaction.Phase.WITHDRAWING) {
                    phase = ShopTransaction.Phase.PAYMENT_UNCERTAIN;
                    needsResave = true;
                    logger.severe("[Shop] Payment outcome needs admin review for " + playerId);
                } else if (phase == ShopTransaction.Phase.PAYING_SELLER) {
                    phase = ShopTransaction.Phase.PAYOUT_UNCERTAIN;
                    needsResave = true;
                    logger.severe("[Shop] Seller payout needs admin review for " + playerId);
                }
                ShopTransaction tx = new ShopTransaction(
                    Objects.requireNonNull(entry.getString("id"), "id"),
                    playerId,
                    ShopTransaction.Kind.valueOf(entry.getString("kind", "")),
                    phase,
                    Objects.requireNonNull(entry.getString("entry-id"), "entry-id"),
                    Objects.requireNonNull(entry.getString("item"), "item"),
                    entry.getInt("amount"),
                    entry.getDouble("money-amount"),
                    Objects.requireNonNull(entry.getString("receipt"), "receipt"),
                    entry.getString("inventory-before"),
                    entry.getString("inventory-after")
                );
                transactions.put(playerId, tx);
            } catch (RuntimeException invalid) {
                storageFaulted = true;
                logger.log(Level.SEVERE, "[Shop] Corrupt shop transaction " + key + "; shop disabled.", invalid);
                return;
            }
        }
        if (needsResave) {
            try {
                writeDurable(serialize());
            } catch (IOException failure) {
                storageFaulted = true;
                logger.log(Level.SEVERE, "[Shop] Failed persisting promoted review state", failure);
            }
        }
    }

    private String serialize() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (ShopTransaction tx : transactions.values()) {
            String path = "transactions." + tx.playerId();
            yaml.set(path + ".id", tx.id());
            yaml.set(path + ".kind", tx.kind().name());
            yaml.set(path + ".phase", tx.phase().name());
            yaml.set(path + ".entry-id", tx.entryId());
            yaml.set(path + ".item", tx.itemData());
            yaml.set(path + ".amount", tx.amount());
            yaml.set(path + ".money-amount", tx.moneyAmount());
            yaml.set(path + ".receipt", tx.receiptId());
            yaml.set(path + ".inventory-before", tx.inventoryBefore());
            yaml.set(path + ".inventory-after", tx.inventoryAfter());
        }
        return yaml.saveToString();
    }

    private void writeDurable(String content) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temporary = Files.createTempFile(parent, "shop-", ".tmp");
        try {
            Files.writeString(temporary, content, StandardCharsets.UTF_8);
            PlayerDataCheckpoint.forceFile(temporary);
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            if (parent != null) {
                PlayerDataCheckpoint.forceDirectory(parent);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
