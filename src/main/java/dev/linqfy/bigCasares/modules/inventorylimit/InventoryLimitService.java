package dev.linqfy.bigCasares.modules.inventorylimit;

import dev.linqfy.bigCasares.module.runtime.InventoryCore;
import dev.linqfy.bigCasares.modules.netheritequest.BossSoulItem;
import org.bukkit.Material;
import org.bukkit.block.Container;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class InventoryLimitService {

    private final Map<Material, Integer> limits;

    public InventoryLimitService(Map<Material, Integer> limits) {
        this.limits = limits;
    }

    private static final int MAX_CONTAINER_DEPTH = 16;

    public int count(ItemStack[] contents, Material material) {
        Map<Material, Integer> counted = new HashMap<>();
        for (ItemStack stack : contents) {
            count(stack, material, counted, 0);
        }
        return counted.getOrDefault(material, 0);
    }

    private void count(ItemStack stack, Material only, Map<Material, Integer> counted, int depth) {
        if (stack == null || stack.getType() == Material.AIR) {
            return;
        }
        Material material = stack.getType();
        if ((only == null ? isLimited(material) : material == only) && !BossSoulItem.isSoul(stack)) {
            counted.merge(material, stack.getAmount(), InventoryLimitService::sumCounts);
        }
        if (depth >= MAX_CONTAINER_DEPTH || !canContainItems(material) || !stack.hasItemMeta()) {
            return;
        }
        if (stack.getItemMeta() instanceof BundleMeta bundle) {
            for (ItemStack nested : bundle.getItems()) {
                count(nested, only, counted, depth + 1);
            }
        } else if (stack.getItemMeta() instanceof BlockStateMeta block && block.hasBlockState()
            && block.getBlockState() instanceof Container container) {
            for (ItemStack nested : container.getSnapshotInventory().getContents()) {
                count(nested, only, counted, depth + 1);
            }
        }
    }

    private static boolean canContainItems(Material material) {
        return material.name().endsWith("BUNDLE") || material.name().endsWith("SHULKER_BOX");
    }

    private static int sumCounts(int first, int second) {
        return (int) Math.min(Integer.MAX_VALUE, (long) first + second);
    }

    public int overflow(ItemStack[] contents, Material material) {
        Integer max = limits.get(material);
        if (max == null) {
            return 0;
        }
        return Math.max(0, count(contents, material) - max);
    }

    public boolean canAccept(ItemStack[] contents, Material material, int incomingAmount) {
        Integer max = limits.get(material);
        if (max == null) {
            return true;
        }
        return (long) count(contents, material) + incomingAmount <= max;
    }

    public int trimOverflow(ItemStack[] contents, Material material) {
        return trimOverflow(contents, material, new ArrayList<>());
    }

    private int trimOverflow(ItemStack[] contents, Material material, List<ItemStack> removed) {
        int overflow = overflow(contents, material);
        int remaining = removeStacks(contents, material, overflow, removed);
        remaining = removeNested(contents, material, remaining, removed, 0);
        return overflow - remaining;
    }

    private static int removeStacks(ItemStack[] contents, Material material, int remaining, List<ItemStack> removed) {
        for (int slot = contents.length - 1; slot >= 0 && remaining > 0; slot--) {
            ItemStack stack = contents[slot];
            if (stack == null || stack.getType() != material || BossSoulItem.isSoul(stack)) {
                continue;
            }
            int take = Math.min(stack.getAmount(), remaining);
            ItemStack drop = stack.clone();
            drop.setAmount(take);
            removed.add(drop);
            int kept = stack.getAmount() - take;
            if (kept == 0) {
                contents[slot] = null;
            } else {
                stack.setAmount(kept);
            }
            remaining -= take;
        }
        return remaining;
    }

    private static int removeNested(ItemStack[] contents, Material material, int remaining, List<ItemStack> removed,
                                    int depth) {
        if (depth >= MAX_CONTAINER_DEPTH) {
            return remaining;
        }
        for (int slot = contents.length - 1; slot >= 0 && remaining > 0; slot--) {
            ItemStack item = contents[slot];
            if (item == null || !canContainItems(item.getType()) || !item.hasItemMeta()) {
                continue;
            }
            if (item.getItemMeta() instanceof BundleMeta bundle) {
                ItemStack[] nested = bundle.getItems().toArray(ItemStack[]::new);
                int left = removeFromContents(nested, material, remaining, removed, depth);
                if (left != remaining) {
                    bundle.setItems(Arrays.stream(nested).filter(java.util.Objects::nonNull).toList());
                    item.setItemMeta(bundle);
                    remaining = left;
                }
            } else if (item.getItemMeta() instanceof BlockStateMeta block && block.hasBlockState()
                && block.getBlockState() instanceof Container container) {
                var inventory = container.getSnapshotInventory();
                ItemStack[] nested = inventory.getContents();
                int left = removeFromContents(nested, material, remaining, removed, depth);
                if (left != remaining) {
                    inventory.setContents(nested);
                    block.setBlockState(container);
                    item.setItemMeta(block);
                    remaining = left;
                }
            }
        }
        return remaining;
    }

    private static int removeFromContents(ItemStack[] contents, Material material, int remaining, List<ItemStack> removed,
                                          int depth) {
        return removeNested(contents, material, removeStacks(contents, material, remaining, removed), removed, depth + 1);
    }

    public boolean isLimited(Material material) {
        return limits.containsKey(material);
    }

    public Map<Material, Integer> countLimitedItemsInStack(ItemStack stack) {
        Map<Material, Integer> counts = new HashMap<>();
        count(stack, null, counts, 0);
        return counts;
    }

    public boolean canAccept(Player player, Material material, int incomingAmount) {
        return canAccept(withCursor(player), material, incomingAmount);
    }

    boolean canAccept(Player player, ItemStack incoming) {
        ItemStack[] contents = withCursor(player);
        return countLimitedItemsInStack(incoming).entrySet().stream()
            .allMatch(entry -> canAccept(contents, entry.getKey(), entry.getValue()));
    }

    public int enforcePlayerInventory(Player player) {
        ItemStack[] contents = withCursor(player);
        List<ItemStack> drops = new ArrayList<>();
        int totalRemoved = 0;
        for (Material material : limits.keySet()) {
            totalRemoved += trimOverflow(contents, material, drops);
        }
        if (totalRemoved > 0) {
            InventoryCore.restore(player, Arrays.copyOf(contents, contents.length - 1));
            InventoryCore.setCursor(player, contents[contents.length - 1]);
            for (ItemStack drop : drops) {
                player.getWorld().dropItemNaturally(player.getLocation(), drop);
            }
        }
        return totalRemoved;
    }

    public void sendLimitMessage(Player player, Material material) {
        Integer max = limits.get(material);
        if (max != null) {
            player.sendMessage("§cNo podes tener mas de " + max + " " + material.name() + " en el inventario.");
        }
    }

    public Map<Material, Integer> limits() {
        return limits;
    }

    private static ItemStack[] withCursor(Player player) {
        ItemStack[] inventory = InventoryCore.snapshot(player);
        ItemStack[] contents = Arrays.copyOf(inventory, inventory.length + 1);
        contents[inventory.length] = InventoryCore.cursor(player);
        return contents;
    }
}
