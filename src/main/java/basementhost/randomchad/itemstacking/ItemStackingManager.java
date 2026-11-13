package basementhost.randomchad.itemstacking;

import basementhost.randomchad.storage.ModuleConfigLoader;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

public class ItemStackingManager {

	private final JavaPlugin plugin;

	private File configFile;
	private YamlConfiguration moduleConfig;

	private final Set<String> filteredWorlds = new HashSet<>();
	private final Set<Material> ignoredMaterials = new HashSet<>();

	public ItemStackingManager(JavaPlugin plugin) {
		this.plugin = plugin;
	}

	public void load() {
		ModuleConfigLoader configLoader = new ModuleConfigLoader(plugin, "item-stacking.yml");

		configFile = configLoader.getConfigFile();
		moduleConfig = configLoader.getConfig();

		loadWorldFilter();
		loadItemFilter();

		plugin.getLogger().info("Item_Stacking module loaded.");
	}

	private void loadWorldFilter() {
		filteredWorlds.clear();

		for (String worldName : moduleConfig.getStringList("world-filter.worlds")) {
			filteredWorlds.add(worldName.toLowerCase(Locale.ROOT));
		}
	}

	private void loadItemFilter() {
		ignoredMaterials.clear();

		for (String materialName : moduleConfig.getStringList("item-filter.ignored-materials")) {
			try {
				ignoredMaterials.add(Material.valueOf(materialName.toUpperCase(Locale.ROOT)));
			} catch (IllegalArgumentException exception) {
				plugin.getLogger().warning("Unknown item-stacking ignored material: " + materialName);
			}
		}
	}

	public boolean isEnabled() {
		return moduleConfig.getBoolean("enabled", true);
	}

	public int getMergeIntervalTicks() {
		return Math.max(1, moduleConfig.getInt("merge.interval-ticks", 100));
	}

	public double getMergeRadiusBlocks() {
		return Math.max(0.1D, moduleConfig.getDouble("merge.radius-blocks", 5.0D));
	}

	public int getMaxStackAmount() {
		return Math.max(1, moduleConfig.getInt("merge.max-stack-amount", 1024));
	}

	public int getMaxMergesPerRun() {
		return Math.max(1, moduleConfig.getInt("merge.max-merges-per-run", 500));
	}

	public int getMaxItemsPerRun() {
		return Math.max(1, moduleConfig.getInt("performance.max-items-per-run", 1024));
	}

	public int getMinItemAgeTicksBeforeMerge() {
		return Math.max(0, moduleConfig.getInt("performance.min-item-age-ticks-before-merge", 20));
	}

	public int getMaxNearbyChecksPerItem() {
		return Math.max(1, moduleConfig.getInt("performance.max-nearby-checks-per-item", 16));
	}

	public boolean shouldUseChunkBatchScan() {
		return moduleConfig.getBoolean("scan.use-chunk-batch-scan", true);
	}

	public int getMaxChunksPerWorldPerRun() {
		return Math.max(1, moduleConfig.getInt("scan.max-chunks-per-world-per-run", 32));
	}

	public boolean isDisplayEnabled() {
		return moduleConfig.getBoolean("display.enabled", true);
	}

	public boolean shouldAlwaysShowDisplayName() {
		return moduleConfig.getBoolean("display.always-show", true);
	}

	public String getDisplayFormat() {
		return moduleConfig.getString("display.format", "{item} x {amount}");
	}

	public int getFirstDropMaxAgeSeconds() {
		return Math.max(1, moduleConfig.getInt("lifetime.first-drop-max-age-seconds", 3600));
	}

	public int getLastMergeMaxAgeSeconds() {
		return Math.max(1, moduleConfig.getInt("lifetime.last-merge-max-age-seconds", 900));
	}

	public boolean shouldUseCustomDespawn() {
		return moduleConfig.getBoolean("lifetime.use-custom-despawn", true);
	}

	public boolean shouldSplitOversizedStacksOnPickup() {
		return moduleConfig.getBoolean("pickup.split-oversized-stacks", true);
	}

	public boolean shouldSplitOnInventoryPickup() {
		return moduleConfig.getBoolean("pickup.split-on-inventory-pickup", true);
	}

	public boolean shouldPlayPickupSound() {
		return moduleConfig.getBoolean("pickup.play-pickup-sound", true);
	}

	public boolean isDebugEnabled() {
		return moduleConfig.getBoolean("debug.enabled", false);
	}

	public NamespacedKey getFirstDropTimeKey() {
		return new NamespacedKey(plugin, "item_stacking_first_drop_time");
	}

	public NamespacedKey getLastMergeTimeKey() {
		return new NamespacedKey(plugin, "item_stacking_last_merge_time");
	}

	public boolean isChunkLimitEnabled() {
		return moduleConfig.getBoolean("chunk-limit.enabled", true);
	}

	public int getChunkLimitIntervalSeconds() {
		return Math.max(1, moduleConfig.getInt("chunk-limit.interval-seconds", 30));
	}

	public int getMaxItemsPerChunk() {
		return Math.max(1, moduleConfig.getInt("chunk-limit.max-items-per-chunk", 192));
	}

	public boolean shouldChunkLimitRespectWorldFilter() {
		return moduleConfig.getBoolean("chunk-limit.respect-world-filter", true);
	}

	public boolean shouldChunkLimitRespectItemFilter() {
		return moduleConfig.getBoolean("chunk-limit.respect-item-filter", false);
	}

	public int getChunkLimitMaxChunksPerRun() {
		return Math.max(1, moduleConfig.getInt("chunk-limit.max-chunks-per-run", 1000));
	}

	public boolean isChunkLimitDebugEnabled() {
		return moduleConfig.getBoolean("chunk-limit.debug", false);
	}

	public ItemStackingChunkLimitRemovePolicy getChunkLimitRemovePolicy() {
		String policyName = moduleConfig.getString("chunk-limit.remove-policy", "OLDEST_FIRST");

		try {
			return ItemStackingChunkLimitRemovePolicy.valueOf(policyName.toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException exception) {
			plugin.getLogger().warning("Unknown item-stacking chunk-limit remove-policy: " + policyName);
			return ItemStackingChunkLimitRemovePolicy.OLDEST_FIRST;
		}
	}

	public ItemStackingWorldFilterMode getWorldFilterMode() {
		String modeName = moduleConfig.getString("world-filter.mode", "BLACKLIST");

		try {
			return ItemStackingWorldFilterMode.valueOf(modeName.toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException exception) {
			plugin.getLogger().warning("Unknown item-stacking world-filter mode: " + modeName);
			return ItemStackingWorldFilterMode.BLACKLIST;
		}
	}

	public boolean isWorldAllowed(World world) {
		String worldName = world.getName().toLowerCase(Locale.ROOT);
		boolean listed = filteredWorlds.contains(worldName);

		if (getWorldFilterMode() == ItemStackingWorldFilterMode.WHITELIST) {
			return listed;
		}

		return !listed;
	}

	public boolean isMaterialIgnored(Material material) {
		return ignoredMaterials.contains(material);
	}

	public boolean shouldIgnoreCustomNamedItems() {
		return moduleConfig.getBoolean("item-filter.ignore-custom-named-items", false);
	}

	public boolean shouldIgnoreLoreItems() {
		return moduleConfig.getBoolean("item-filter.ignore-lore-items", false);
	}

	public boolean shouldIgnoreEnchantedItems() {
		return moduleConfig.getBoolean("item-filter.ignore-enchanted-items", false);
	}

	public boolean shouldIgnoreDamagedItems() {
		return moduleConfig.getBoolean("item-filter.ignore-damaged-items", false);
	}

	public boolean shouldIgnoreCustomModelDataItems() {
		return moduleConfig.getBoolean("item-filter.ignore-custom-model-data-items", false);
	}

	public boolean shouldIgnoreShulkerBoxes() {
		return moduleConfig.getBoolean("item-filter.ignore-shulker-boxes", true);
	}

	public boolean shouldIgnoreItemStack(ItemStack stack) {
		if (stack == null || stack.getType().isAir()) {
			return true;
		}

		Material material = stack.getType();

		if (isMaterialIgnored(material)) {
			return true;
		}

		if (shouldIgnoreShulkerBoxes() && isShulkerBox(material)) {
			return true;
		}

		if (!stack.hasItemMeta()) {
			return false;
		}

		ItemMeta meta = stack.getItemMeta();

		if (meta == null) {
			return false;
		}

		if (shouldIgnoreCustomNamedItems() && meta.hasCustomName()) {
			return true;
		}

		if (shouldIgnoreLoreItems() && meta.hasLore()) {
			return true;
		}

		if (shouldIgnoreEnchantedItems() && meta.hasEnchants()) {
			return true;
		}

		if (shouldIgnoreCustomModelDataItems() && meta.hasCustomModelDataComponent()) {
			return true;
		}

		if (shouldIgnoreDamagedItems() && meta instanceof Damageable damageable && damageable.hasDamage()) {
			return true;
		}

		return false;
	}

	private boolean isShulkerBox(Material material) {
		String name = material.name();

		return name.equals("SHULKER_BOX") || name.endsWith("_SHULKER_BOX");
	}

	public String getItemFilterText() {
		return "customName=" + shouldIgnoreCustomNamedItems()
				+ ", lore=" + shouldIgnoreLoreItems()
				+ ", enchanted=" + shouldIgnoreEnchantedItems()
				+ ", damaged=" + shouldIgnoreDamagedItems()
				+ ", customModelData=" + shouldIgnoreCustomModelDataItems()
				+ ", shulkerBoxes=" + shouldIgnoreShulkerBoxes();
	}


	public File getConfigFile() {
		return configFile;
	}

	public String getIgnoredMaterialsText() {
		if (ignoredMaterials.isEmpty()) {
			return "[]";
		}

		return ignoredMaterials.stream()
				.map(Material::name)
				.sorted()
				.collect(Collectors.joining(", ", "[", "]"));
	}

	public String getFilteredWorldsText() {
		if (filteredWorlds.isEmpty()) {
			return "[]";
		}

		return filteredWorlds.stream()
				.sorted()
				.collect(Collectors.joining(", ", "[", "]"));
	}
}
