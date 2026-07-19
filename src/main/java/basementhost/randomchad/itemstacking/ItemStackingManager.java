package basementhost.randomchad.itemstacking;

import basementhost.randomchad.storage.ModuleConfigLoader;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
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