package dev.linqfy.bigCasares.modules.auctionhouse;

import dev.linqfy.bigCasares.module.runtime.PlayerDataCheckpoint;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

/** Keeps the live auction in {@code data/live-auction.yml}: the lot queue in order and the sales under review. */
final class YamlLiveAuctionStore implements LiveAuctionStore<ItemStack> {

    private final Path file;
    private final Logger logger;

    YamlLiveAuctionStore(Path file, Logger logger) {
        this.file = file;
        this.logger = logger;
    }

    @Override
    public Snapshot<ItemStack> load() {
        if (!Files.exists(file)) return Snapshot.empty();
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file.toFile());
        } catch (IOException | InvalidConfigurationException failure) {
            // Refusing to start keeps the unreadable file (and the lots inside it) from being overwritten.
            throw new IllegalStateException("Could not read " + file, failure);
        }
        List<LiveLot<ItemStack>> queue = new ArrayList<>();
        for (Object entry : yaml.getMapList("queue")) {
            try {
                queue.add(readLot(section(entry)));
            } catch (RuntimeException invalid) {
                warn("Skipping invalid lot: " + invalid.getMessage());
            }
        }
        List<LiveReview<ItemStack>> reviews = new ArrayList<>();
        ConfigurationSection reviewSection = yaml.getConfigurationSection("reviews");
        if (yaml.contains("reviews") && reviewSection == null) throw new IllegalStateException("Invalid reviews in " + file);
        if (reviewSection != null) {
            for (String key : reviewSection.getKeys(false)) {
                ConfigurationSection entry = reviewSection.getConfigurationSection(key);
                if (entry == null) throw new IllegalStateException("Invalid review " + key + " in " + file);
                // A sale under review holds money or an item: an unreadable one must stop the load, not vanish.
                reviews.add(new LiveReview<>(readLot(entry.getConfigurationSection("lot")),
                    UUID.fromString(entry.getString("bidder", "")), entry.getString("bidder-name"),
                    entry.getLong("amount"), entry.getString("receipt", key),
                    LiveReview.Phase.valueOf(entry.getString("phase", ""))));
            }
        }
        List<Deposit<ItemStack>> deposits = new ArrayList<>();
        ConfigurationSection depositSection = yaml.getConfigurationSection("deposits");
        if (yaml.contains("deposits") && depositSection == null) throw new IllegalStateException("Invalid deposits in " + file);
        if (depositSection != null) {
            for (String key : depositSection.getKeys(false)) {
                ConfigurationSection entry = depositSection.getConfigurationSection(key);
                if (entry == null) throw new IllegalStateException("Invalid deposit " + key + " in " + file);
                // A deposit decides whether an admin's item is a lot or still theirs: unreadable stops the load.
                deposits.add(new Deposit<>(readLot(entry.getConfigurationSection("lot")), entry.getString("receipt", key)));
            }
        }
        return new Snapshot<>(Math.max(1, yaml.getLong("next-id", 1)), queue, reviews, deposits);
    }

    @Override
    public void save(Snapshot<ItemStack> snapshot) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("next-id", snapshot.nextId());
        List<java.util.Map<String, Object>> queue = new ArrayList<>();
        for (LiveLot<ItemStack> lot : snapshot.queue()) queue.add(lotMap(lot));
        yaml.set("queue", queue);
        ConfigurationSection reviewSection = yaml.createSection("reviews");
        for (LiveReview<ItemStack> review : snapshot.reviews()) {
            ConfigurationSection entry = reviewSection.createSection(review.receipt());
            entry.createSection("lot", lotMap(review.lot()));
            entry.set("bidder", review.bidder().toString());
            entry.set("bidder-name", review.bidderName());
            entry.set("amount", review.amount());
            entry.set("receipt", review.receipt());
            entry.set("phase", review.phase().name());
        }
        ConfigurationSection depositSection = yaml.createSection("deposits");
        for (Deposit<ItemStack> deposit : snapshot.deposits()) {
            ConfigurationSection entry = depositSection.createSection(deposit.receipt());
            entry.createSection("lot", lotMap(deposit.lot()));
            entry.set("receipt", deposit.receipt());
        }
        try {
            boolean newDirectory = !Files.isDirectory(file.getParent());
            Files.createDirectories(file.getParent());
            if (newDirectory && file.getParent().getParent() != null) {
                PlayerDataCheckpoint.forceDirectory(file.getParent().getParent());
            }
            Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temporary, yaml.saveToString());
            PlayerDataCheckpoint.forceFile(temporary);
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            PlayerDataCheckpoint.forceDirectory(file.getParent());
        } catch (IOException failure) {
            throw new IllegalStateException("Could not save " + file, failure);
        }
    }

    private static java.util.Map<String, Object> lotMap(LiveLot<ItemStack> lot) {
        java.util.Map<String, Object> map = new java.util.LinkedHashMap<>();
        map.put("id", lot.id());
        map.put("item", lot.item());
        map.put("base", lot.base());
        map.put("added-by", lot.addedBy().toString());
        map.put("added-by-name", lot.addedByName());
        return map;
    }

    private static ConfigurationSection section(Object entry) {
        YamlConfiguration holder = new YamlConfiguration();
        if (!(entry instanceof java.util.Map<?, ?> map)) throw new IllegalArgumentException("not a map");
        return holder.createSection("lot", map);
    }

    private static LiveLot<ItemStack> readLot(ConfigurationSection entry) {
        if (entry == null) throw new IllegalArgumentException("missing lot");
        Object raw = entry.get("item");
        ItemStack item = raw instanceof ItemStack stack ? stack : null;
        if (item == null || item.getType().isAir()) throw new IllegalArgumentException("missing item");
        return new LiveLot<>(entry.getLong("id"), item, entry.getLong("base"),
            UUID.fromString(entry.getString("added-by", "")), entry.getString("added-by-name"));
    }

    private void warn(String message) {
        if (logger != null) logger.warning("[Subastas] " + message);
    }
}
