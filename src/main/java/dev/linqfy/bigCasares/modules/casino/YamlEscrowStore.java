package dev.linqfy.bigCasares.modules.casino;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

final class YamlEscrowStore implements CasinoEscrow.Store {

    private final File file;
    private final Logger logger;

    YamlEscrowStore(File file, Logger logger) {
        this.file = file;
        this.logger = logger;
    }

    @Override
    public CasinoEscrow.Ledger load() {
        YamlConfiguration yaml = new YamlConfiguration();
        if (!Files.notExists(file.toPath())) {
            try {
                yaml.load(file);
            } catch (IOException failure) {
                throw new UncheckedIOException("Could not read the casino escrow ledger", failure);
            } catch (InvalidConfigurationException failure) {
                throw new IllegalStateException("Invalid casino escrow ledger " + file, failure);
            }
        }
        return new CasinoEscrow.Ledger(loadHolds(yaml), loadPayouts(yaml));
    }

    private Map<String, CasinoEscrow.Hold> loadHolds(YamlConfiguration yaml) {
        Map<String, CasinoEscrow.Hold> holds = new LinkedHashMap<>();
        ConfigurationSection section = yaml.getConfigurationSection("holds");
        if (section == null) {
            return holds;
        }
        for (String index : section.getKeys(false)) {
            ConfigurationSection entry = section.getConfigurationSection(index);
            if (entry == null) {
                continue;
            }
            try {
                holds.put(entry.getString("key", index), new CasinoEscrow.Hold(
                    UUID.fromString(entry.getString("player", "")), entry.getLong("amount")));
            } catch (IllegalArgumentException invalid) {
                logger.warning("[Casino] Ignoring invalid escrow entry " + index);
            }
        }
        return holds;
    }

    private Map<UUID, CasinoEscrow.Payout> loadPayouts(YamlConfiguration yaml) {
        Map<UUID, CasinoEscrow.Payout> payouts = new LinkedHashMap<>();
        ConfigurationSection section = yaml.getConfigurationSection("payouts");
        if (section == null && !yaml.isSet("payouts")) return payouts;
        if (section == null) throw new IllegalStateException("Invalid casino payouts section in " + file);
        for (String id : section.getKeys(false)) {
            ConfigurationSection entry = section.getConfigurationSection(id);
            if (entry == null || !entry.isString("key") || !entry.isBoolean("started") || entry.getLong("amount") <= 0) {
                throw new IllegalStateException("Invalid casino payout " + id + " in " + file);
            }
            payouts.put(UUID.fromString(id), new CasinoEscrow.Payout(entry.getString("key"),
                UUID.fromString(entry.getString("player", "")), entry.getLong("amount"), entry.getBoolean("started")));
        }
        return payouts;
    }

    @Override
    public void save(CasinoEscrow.Ledger ledger) {
        YamlConfiguration yaml = new YamlConfiguration();
        int index = 0;
        for (Map.Entry<String, CasinoEscrow.Hold> entry : ledger.holds().entrySet()) {
            String path = "holds." + index++;
            yaml.set(path + ".key", entry.getKey());
            yaml.set(path + ".player", entry.getValue().player().toString());
            yaml.set(path + ".amount", entry.getValue().amount());
        }
        ledger.payouts().forEach((id, payout) -> {
            String path = "payouts." + id;
            yaml.set(path + ".key", payout.key());
            yaml.set(path + ".player", payout.player().toString());
            yaml.set(path + ".amount", payout.amount());
            yaml.set(path + ".started", payout.started());
        });
        try {
            CasinoFiles.durableSave(yaml, file);
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not save the casino escrow ledger", failure);
        }
    }
}
