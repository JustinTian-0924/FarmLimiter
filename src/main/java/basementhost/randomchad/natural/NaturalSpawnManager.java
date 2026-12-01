package basementhost.randomchad.natural;

import basementhost.randomchad.storage.*;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.EntityType;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;

public class NaturalSpawnManager {

	private final JavaPlugin plugin;

	private final Map<String, SpawnPool> totalPools = new HashMap<>();
	private final Map<String, Map<String, SpawnPool>> entityPools = new HashMap<>();
	private final Map<String, Long> lastAccessTimes = new HashMap<>();

	private final RegionLoadState regionState = new RegionLoadState();

	private File configFile;
	private YamlConfiguration moduleConfig;
	private RegionStorageConfig storageConfig;

	private File dataRootFolder;

	// The manager monitor protects the resource tables, configuration and region state.
	// If both locks are needed, take the manager monitor before dataSaveLock.
	private final Object dataSaveLock = new Object();
	private long saveGeneration;

	private final AsyncSaveGuard asyncSaveGuard = new AsyncSaveGuard();

	public NaturalSpawnManager(JavaPlugin plugin) {
		this.plugin = plugin;
	}

	public synchronized void load() {
		loadModuleConfig();
		loadDataRoot();

		totalPools.clear();
		entityPools.clear();
		lastAccessTimes.clear();
		regionState.clear();
		asyncSaveGuard.clear();

		plugin.getLogger().info("Natural spawn regional data storage initialized.");
	}

	public synchronized void reload() {
		save();
		if (regionState.getDirtyRegionCount() > 0) {
			throw new IllegalStateException("Natural spawn data could not be saved before reload.");
		}
		load();
	}

	private void loadModuleConfig() {
		ModuleConfigLoader configLoader = new ModuleConfigLoader(plugin, "natural-spawn-rate-limit.yml");

		configFile = configLoader.getConfigFile();
		moduleConfig = configLoader.getConfig();
		storageConfig = new RegionStorageConfig(moduleConfig);
	}

	private void loadDataRoot() {
		dataRootFolder = DataRootLoader.load(plugin, "natural-spawn-rate-limit");
	}


	private void ensureRegionLoaded(String regionId) {
		if (regionState.isLoaded(regionId)) {
			regionState.touch(regionId);
			return;
		}

		File regionFile = getRegionFile(regionId);

		if (!regionFile.exists()) {
			return;
		}

		YamlConfiguration regionConfig = YamlConfiguration.loadConfiguration(regionFile);
		ConfigurationSection chunksSection = regionConfig.getConfigurationSection("chunks");

		if (chunksSection == null) {
			regionState.markLoaded(regionId);
			enforceLoadedRegionLimit();
			return;
		}

		long now = System.currentTimeMillis();

		for (String chunkKey : chunksSection.getKeys(false)) {
			String basePath = "chunks." + chunkKey;

			long lastAccessTime = regionConfig.getLong(basePath + ".last-access-time", now);

			if (regionConfig.isConfigurationSection(basePath + ".total")) {
				int resource = regionConfig.getInt(basePath + ".total.resource", getTotalMaxResource());
				long lastRegenTime = regionConfig.getLong(basePath + ".total.last-regen-time", now);

				SpawnPool totalPool = new SpawnPool(resource, lastRegenTime);
				applyTotalRegen(totalPool);

				totalPools.put(chunkKey, totalPool);
			}

			ConfigurationSection entitiesSection = regionConfig.getConfigurationSection(basePath + ".entities");

			if (entitiesSection != null) {
				Map<String, SpawnPool> perChunkEntityPools = new HashMap<>();

				for (String entityTypeName : entitiesSection.getKeys(false)) {
					int resource = entitiesSection.getInt(entityTypeName + ".resource", getEntityMaxResource(entityTypeName));
					long lastRegenTime = entitiesSection.getLong(entityTypeName + ".last-regen-time", now);

					SpawnPool entityPool = new SpawnPool(resource, lastRegenTime);
					applyEntityRegen(entityTypeName, entityPool);

					perChunkEntityPools.put(entityTypeName, entityPool);
				}

				if (!perChunkEntityPools.isEmpty()) {
					entityPools.put(chunkKey, perChunkEntityPools);
				}
			}

			lastAccessTimes.put(chunkKey, lastAccessTime);
		}

		regionState.markLoaded(regionId);
		enforceLoadedRegionLimit();
	}

	public synchronized void save() {
		cleanup();
		SaveBatch batch = createSaveBatch();

		synchronized (dataSaveLock) {
			// A pending async snapshot must not overwrite this final save.
			saveGeneration++;
			asyncSaveGuard.clear();
			writeSaveBatch(batch);
		}
		finishSavedRegions(batch.savedVersions());
	}

	public void saveAsync() {
		SaveBatch batch = prepareAsyncSave();
		if (batch == null) {
			return;
		}

		try {
			Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> writeAsync(batch));
		} catch (RuntimeException exception) {
			finishAsyncSave(batch);
			throw exception;
		}
	}

	private synchronized SaveBatch prepareAsyncSave() {
		if (dataRootFolder == null || !asyncSaveGuard.tryStart()) {
			return null;
		}
		try {
			cleanup();
			SaveBatch batch = createSaveBatch();
			if (!batch.snapshots().isEmpty()) {
				return batch;
			}
			asyncSaveGuard.finish();
			return null;
		} catch (RuntimeException exception) {
			asyncSaveGuard.finish();
			throw exception;
		}
	}

	private SaveBatch createSaveBatch() {
		Map<String, Long> versions = regionState.snapshotDirtyVersions();
		return new SaveBatch(saveGeneration, versions, createRegionSnapshots(versions.keySet()), new HashMap<>());
	}

	private void writeAsync(SaveBatch batch) {
		try {
			synchronized (dataSaveLock) {
				if (batch.generation() == saveGeneration) {
					writeSaveBatch(batch);
				}
			}
		} finally {
			if (finishAsyncSave(batch) && plugin.isEnabled()) {
				saveAsync();
			}
		}
	}

	private void writeSaveBatch(SaveBatch batch) {
		for (Map.Entry<String, RegionSnapshot> entry : batch.snapshots().entrySet()) {
			String regionId = entry.getKey();
			if (writeRegionSnapshot(regionId, entry.getValue())) {
				batch.savedVersions().put(regionId, batch.versions().get(regionId));
			}
		}
	}

	private synchronized boolean finishAsyncSave(SaveBatch batch) {
		if (batch.generation() != saveGeneration) {
			return false;
		}
		try {
			finishSavedRegions(batch.savedVersions());
		} finally {
			asyncSaveGuard.finish();
		}
		return asyncSaveGuard.consumeQueued();
	}

	private void finishSavedRegions(Map<String, Long> savedVersions) {
		RegionSaveCompletionHelper.clearSavedDirtyRegions(regionState, savedVersions);
		int unloadedRegions = enforceLoadedRegionLimit();
		RegionSaveCompletionHelper.logUnloadedRegions(plugin, "Natural_Spawn_Rate_Limit", unloadedRegions);
	}

	private Map<String, RegionSnapshot> createRegionSnapshots(Set<String> regionIds) {
		Map<String, RegionSnapshot> snapshots = new HashMap<>();

		for (String regionId : regionIds) {
			RegionSnapshot snapshot = new RegionSnapshot();

			Set<String> chunkKeys = new HashSet<>();
			chunkKeys.addAll(totalPools.keySet());
			chunkKeys.addAll(entityPools.keySet());
			chunkKeys.addAll(lastAccessTimes.keySet());

			for (String chunkKey : chunkKeys) {
				String chunkRegionId = getRegionIdFromChunkKey(chunkKey);

				if (!regionId.equals(chunkRegionId)) {
					continue;
				}

				ChunkSnapshot chunkSnapshot = new ChunkSnapshot();

				SpawnPool totalPool = totalPools.get(chunkKey);

				if (totalPool != null) {
					chunkSnapshot.totalPool = new SpawnPoolSnapshot(
							totalPool.resource,
							totalPool.lastRegenTime
					);
				}

				Map<String, SpawnPool> perEntityPools = entityPools.get(chunkKey);

				if (perEntityPools != null) {
					for (Map.Entry<String, SpawnPool> entityEntry : perEntityPools.entrySet()) {
						SpawnPool pool = entityEntry.getValue();

						chunkSnapshot.entityPools.put(
								entityEntry.getKey(),
								new SpawnPoolSnapshot(
										pool.resource,
										pool.lastRegenTime
								)
						);
					}
				}

				chunkSnapshot.lastAccessTime = lastAccessTimes.getOrDefault(chunkKey, System.currentTimeMillis());

				if (chunkSnapshot.totalPool != null || !chunkSnapshot.entityPools.isEmpty()) {
					snapshot.chunks.put(chunkKey, chunkSnapshot);
				}
			}

			snapshots.put(regionId, snapshot);
		}

		return snapshots;
	}

	private boolean writeRegionSnapshot(String regionId, RegionSnapshot snapshot) {
		File regionFile = getRegionFile(regionId);

		if (snapshot.chunks.isEmpty()) {
			return RegionFileIoHelper.deleteEmptyRegionFile(
					plugin,
					regionFile,
					"Unable to delete empty natural spawn region data file"
			);
		}
		RegionFileIoHelper.ensureParentFolderExists(regionFile);

		YamlConfiguration regionConfig = new YamlConfiguration();

		for (Map.Entry<String, ChunkSnapshot> chunkEntry : snapshot.chunks.entrySet()) {
			String chunkKey = chunkEntry.getKey();
			ChunkSnapshot chunkSnapshot = chunkEntry.getValue();

			String basePath = "chunks." + chunkKey;

			regionConfig.set(basePath + ".last-access-time", chunkSnapshot.lastAccessTime);

			if (chunkSnapshot.totalPool != null) {
				regionConfig.set(basePath + ".total.resource", chunkSnapshot.totalPool.resource);
				regionConfig.set(basePath + ".total.last-regen-time", chunkSnapshot.totalPool.lastRegenTime);
			}

			for (Map.Entry<String, SpawnPoolSnapshot> entityEntry : chunkSnapshot.entityPools.entrySet()) {
				String entityTypeName = entityEntry.getKey();
				SpawnPoolSnapshot pool = entityEntry.getValue();

				regionConfig.set(basePath + ".entities." + entityTypeName + ".resource", pool.resource);
				regionConfig.set(basePath + ".entities." + entityTypeName + ".last-regen-time", pool.lastRegenTime);
			}
		}

		try {
			regionConfig.save(regionFile);
			return true;
		} catch (IOException exception) {
			plugin.getLogger().log(Level.WARNING,
					"An error occurred when saving natural spawn region data file: " + regionFile, exception);
			return false;
		}
	}

	public synchronized void cleanup() {
		int removed = cleanupAndGetRemovedCount();

		if (removed > 0) {
			plugin.getLogger().info("Natural_Spawn_Rate_Limit cleanup removed " + removed + " chunk records. Remaining loaded tracked chunks: " + getTrackedChunkCount());
		}

		int unloadedRegions = enforceLoadedRegionLimit();

		RegionSaveCompletionHelper.logUnloadedRegions(plugin, "Natural_Spawn_Rate_Limit", unloadedRegions);
	}

	public synchronized int cleanupAndGetRemovedCount() {
		long now = System.currentTimeMillis();

		int before = getTrackedChunkCount();

		Set<String> allChunkKeys = new HashSet<>();
		allChunkKeys.addAll(totalPools.keySet());
		allChunkKeys.addAll(entityPools.keySet());
		allChunkKeys.addAll(lastAccessTimes.keySet());

		for (String chunkKey : allChunkKeys) {
			String regionId = getRegionIdFromChunkKey(chunkKey);

			SpawnPool totalPool = totalPools.get(chunkKey);

			if (totalPool != null) {
				int beforeResource = totalPool.resource;
				long beforeRegenTime = totalPool.lastRegenTime;

				applyTotalRegen(totalPool);

				if (beforeResource != totalPool.resource || beforeRegenTime != totalPool.lastRegenTime) {
					markRegionDirty(regionId);
				}
			}

			Map<String, SpawnPool> perEntityPools = entityPools.get(chunkKey);

			if (perEntityPools != null) {
				Iterator<Map.Entry<String, SpawnPool>> iterator = perEntityPools.entrySet().iterator();

				while (iterator.hasNext()) {
					Map.Entry<String, SpawnPool> entry = iterator.next();
					String entityTypeName = entry.getKey();
					SpawnPool pool = entry.getValue();

					int beforeResource = pool.resource;
					long beforeRegenTime = pool.lastRegenTime;

					applyEntityRegen(entityTypeName, pool);

					if (beforeResource != pool.resource || beforeRegenTime != pool.lastRegenTime) {
						markRegionDirty(regionId);
					}

					if (shouldUnloadWhenFull() && pool.resource >= getEntityMaxResource(entityTypeName)) {
						iterator.remove();
						markRegionDirty(regionId);
					}
				}

				if (perEntityPools.isEmpty()) {
					entityPools.remove(chunkKey);
					markRegionDirty(regionId);
				}
			}

			if (shouldRemoveChunk(chunkKey, now)) {
				totalPools.remove(chunkKey);
				entityPools.remove(chunkKey);
				lastAccessTimes.remove(chunkKey);
				markRegionDirty(regionId);
			}
		}

		return before - getTrackedChunkCount();
	}

	private boolean shouldRemoveChunk(String chunkKey, long now) {
		Long lastAccess = lastAccessTimes.get(chunkKey);

		if (lastAccess == null) {
			return true;
		}

		long ttlMillis = getInactiveTtlSeconds() * 1000L;

		if (ttlMillis > 0 && now - lastAccess >= ttlMillis) {
			return true;
		}

		if (!shouldUnloadWhenFull()) {
			return false;
		}

		SpawnPool totalPool = totalPools.get(chunkKey);
		Map<String, SpawnPool> perEntityPools = entityPools.get(chunkKey);

		boolean totalFullOrMissing = totalPool == null || totalPool.resource >= getTotalMaxResource();
		boolean noEntityPools = perEntityPools == null || perEntityPools.isEmpty();

		return totalFullOrMissing && noEntityPools;
	}

	public synchronized int getTrackedChunkCount() {
		Set<String> allChunkKeys = new HashSet<>();
		allChunkKeys.addAll(totalPools.keySet());
		allChunkKeys.addAll(entityPools.keySet());
		allChunkKeys.addAll(lastAccessTimes.keySet());
		return allChunkKeys.size();
	}

	public synchronized int getLoadedRegionCount() {
		return regionState.getLoadedRegionCount();
	}

	public synchronized int getDirtyRegionCount() {
		return regionState.getDirtyRegionCount();
	}

	public synchronized int unloadSavedEmptyRegions() {
		return RegionUnloadHelper.unloadSavedEmptyRegions(
				regionState,
				shouldUnloadEmptyRegionsAfterSave(),
				this::regionHasTrackedChunks
		);
	}

	public synchronized int enforceLoadedRegionLimit() {
		return RegionUnloadHelper.enforceLoadedRegionLimit(
				plugin,
				"Natural_Spawn_Rate_Limit",
				regionState,
				shouldUnloadEmptyRegionsAfterSave(),
				getMaxLoadedRegions(),
				shouldUnloadInactiveLoadedRegions(),
				getLoadedRegionInactiveTtlSeconds(),
				getMaxRegionUnloadsPerCleanup(),
				this::regionHasTrackedChunks,
				this::unloadRegionFromMemory
		);
	}


	private void unloadRegionFromMemory(String regionId) {
		Set<String> chunkKeys = new HashSet<>();

		chunkKeys.addAll(totalPools.keySet());
		chunkKeys.addAll(entityPools.keySet());
		chunkKeys.addAll(lastAccessTimes.keySet());

		for (String chunkKey : chunkKeys) {
			if (!regionId.equals(getRegionIdFromChunkKey(chunkKey))) {
				continue;
			}

			totalPools.remove(chunkKey);
			entityPools.remove(chunkKey);
			lastAccessTimes.remove(chunkKey);
		}

		regionState.removeLoadedRegion(regionId);
	}

	private boolean regionHasTrackedChunks(String regionId) {
		for (String chunkKey : totalPools.keySet()) {
			if (regionId.equals(getRegionIdFromChunkKey(chunkKey))) {
				return true;
			}
		}

		for (String chunkKey : entityPools.keySet()) {
			if (regionId.equals(getRegionIdFromChunkKey(chunkKey))) {
				return true;
			}
		}

		for (String chunkKey : lastAccessTimes.keySet()) {
			if (regionId.equals(getRegionIdFromChunkKey(chunkKey))) {
				return true;
			}
		}

		return false;
	}

	public boolean isAsyncSaveRunning() {
		return asyncSaveGuard.isRunning();
	}

	public boolean isAsyncSaveQueued() {
		return asyncSaveGuard.isQueued();
	}

	private void markRegionDirty(String regionId) {
		regionState.markDirty(regionId);
	}

	public synchronized boolean isEnabled() {
		return moduleConfig.getBoolean("enabled", true);
	}

	public synchronized boolean isDebugEnabled() {
		return moduleConfig.getBoolean("debug.enabled", false);
	}

	public synchronized boolean shouldLogAllCreatureSpawns() {
		return moduleConfig.getBoolean("debug.log-all-creature-spawns", false);
	}

	public synchronized boolean shouldLogIgnoredSpawnReasons() {
		return moduleConfig.getBoolean("debug.log-ignored-spawn-reasons", true);
	}

	public synchronized boolean shouldLogConsume() {
		return moduleConfig.getBoolean("debug.log-consume", true);
	}

	public synchronized boolean shouldLogCancel() {
		return moduleConfig.getBoolean("debug.log-cancel", true);
	}

	public synchronized void setDebug(boolean enabled, boolean logAllCreatureSpawns) {
		moduleConfig.set("debug.enabled", enabled);
		moduleConfig.set("debug.log-all-creature-spawns", logAllCreatureSpawns);

		saveModuleConfig();
	}

	private void saveModuleConfig() {
		if (moduleConfig == null || configFile == null) {
			return;
		}

		try {
			moduleConfig.save(configFile);
		} catch (IOException e) {
			plugin.getLogger().warning("An error occurred when saving modules/natural-spawn-rate-limit.yml!");
			e.printStackTrace();
		}
	}

	public void debugLog(String message) {
		if (!isDebugEnabled()) {
			return;
		}

		plugin.getLogger().info("[NaturalSpawnDebug] " + message);
	}

	public synchronized boolean shouldLimitSpawnReason(CreatureSpawnEvent.SpawnReason spawnReason) {
		List<String> limitedReasons = moduleConfig.getStringList("limited-spawn-reasons");

		if (limitedReasons.isEmpty()) {
			return spawnReason == CreatureSpawnEvent.SpawnReason.NATURAL;
		}

		String currentReasonName = spawnReason.name();

		for (String reasonName : limitedReasons) {
			if (reasonName.equalsIgnoreCase(currentReasonName)) {
				return true;
			}
		}

		return false;
	}

	public SpawnResult consumeSpawnResource(Chunk chunk, EntityType entityType) {
		return consumeSpawnResource(getChunkKey(chunk), entityType.name());
	}

	private synchronized SpawnResult consumeSpawnResource(String chunkKey, String entityTypeName) {
		String regionId = getRegionIdFromChunkKey(chunkKey);
		ensureRegionLoaded(regionId);
		lastAccessTimes.put(chunkKey, System.currentTimeMillis());

		SpawnPool totalPool = totalPools.computeIfAbsent(chunkKey, key -> createTotalPool());
		applyTotalRegen(totalPool);

		SpawnPool entityPool = null;
		if (hasEntityLimit(entityTypeName)) {
			Map<String, SpawnPool> perChunkEntityPools = entityPools.computeIfAbsent(chunkKey, key -> new HashMap<>());
			entityPool = perChunkEntityPools.computeIfAbsent(entityTypeName, key -> createEntityPool(entityTypeName));
			applyEntityRegen(entityTypeName, entityPool);
		}

		// Verify both limits before spending either. Cleanup and saves cannot run between these steps.
		int totalBefore = totalPool.resource;
		int entityBefore = entityPool == null ? -1 : entityPool.resource;
		boolean allowed = totalBefore > 0 && (entityPool == null || entityBefore > 0);
		if (allowed) {
			totalPool.resource--;
			if (entityPool != null) {
				entityPool.resource--;
			}
		}
		markRegionDirty(regionId);
		return new SpawnResult(allowed, totalBefore, totalPool.resource, entityBefore,
				entityPool == null ? -1 : entityPool.resource);
	}

	public int peekRemainingTotalResource(Chunk chunk) {
		return peekRemainingTotalResource(getChunkKey(chunk));
	}

	private synchronized int peekRemainingTotalResource(String chunkKey) {
		ensureRegionLoaded(getRegionIdFromChunkKey(chunkKey));

		SpawnPool totalPool = totalPools.get(chunkKey);

		if (totalPool == null) {
			return getTotalMaxResource();
		}

		applyTotalRegen(totalPool);

		return totalPool.resource;
	}

	public int peekRemainingEntityResource(Chunk chunk, EntityType entityType) {
		return peekRemainingEntityResource(getChunkKey(chunk), entityType.name());
	}

	private synchronized int peekRemainingEntityResource(String chunkKey, String entityTypeName) {
		if (!hasEntityLimit(entityTypeName)) {
			return -1;
		}

		ensureRegionLoaded(getRegionIdFromChunkKey(chunkKey));

		Map<String, SpawnPool> perChunkEntityPools = entityPools.get(chunkKey);

		if (perChunkEntityPools == null) {
			return getEntityMaxResource(entityTypeName);
		}

		SpawnPool entityPool = perChunkEntityPools.get(entityTypeName);

		if (entityPool == null) {
			return getEntityMaxResource(entityTypeName);
		}

		applyEntityRegen(entityTypeName, entityPool);

		return entityPool.resource;
	}

	private SpawnPool createTotalPool() {
		return new SpawnPool(getTotalMaxResource(), System.currentTimeMillis());
	}

	private SpawnPool createEntityPool(String entityTypeName) {
		return new SpawnPool(getEntityMaxResource(entityTypeName), System.currentTimeMillis());
	}

	private void applyTotalRegen(SpawnPool pool) {
		applyRegen(
				pool,
				getTotalMaxResource(),
				getTotalRegenAmount(),
				getTotalRegenIntervalSeconds()
		);
	}

	private void applyEntityRegen(String entityTypeName, SpawnPool pool) {
		applyRegen(
				pool,
				getEntityMaxResource(entityTypeName),
				getEntityRegenAmount(entityTypeName),
				getEntityRegenIntervalSeconds(entityTypeName)
		);
	}

	private void applyRegen(SpawnPool pool, int maxResource, int regenAmount, int regenIntervalSeconds) {
		if (regenIntervalSeconds <= 0) {
			return;
		}

		long intervalMillis = regenIntervalSeconds * 1000L;
		long now = System.currentTimeMillis();

		if (pool.resource >= maxResource) {
			pool.resource = maxResource;
			pool.lastRegenTime = now;
			return;
		}

		long passedTime = now - pool.lastRegenTime;

		if (passedTime < intervalMillis) {
			return;
		}

		long regenTimes = passedTime / intervalMillis;
		int totalRegen = (int) regenTimes * regenAmount;

		pool.resource = Math.min(maxResource, pool.resource + totalRegen);
		pool.lastRegenTime += regenTimes * intervalMillis;

		if (pool.resource >= maxResource) {
			pool.resource = maxResource;
			pool.lastRegenTime = now;
		}
	}

	private boolean hasEntityLimit(String entityTypeName) {
		return moduleConfig.isConfigurationSection("per-entity." + entityTypeName);
	}

	public synchronized int getTotalMaxResource() {
		return moduleConfig.getInt("total.max-resource", 500);
	}

	public synchronized int getTotalRegenIntervalSeconds() {
		return moduleConfig.getInt("total.regen-interval-seconds", 600);
	}

	public synchronized int getTotalRegenAmount() {
		return moduleConfig.getInt("total.regen-amount", 25);
	}

	public synchronized int getEntityMaxResource(String entityTypeName) {
		return moduleConfig.getInt(
				"per-entity." + entityTypeName + ".max-resource",
				getTotalMaxResource()
		);
	}

	public synchronized int getEntityRegenIntervalSeconds(String entityTypeName) {
		return moduleConfig.getInt(
				"per-entity." + entityTypeName + ".regen-interval-seconds",
				getTotalRegenIntervalSeconds()
		);
	}

	public synchronized int getEntityRegenAmount(String entityTypeName) {
		return moduleConfig.getInt(
				"per-entity." + entityTypeName + ".regen-amount",
				getTotalRegenAmount()
		);
	}

	private boolean shouldUnloadWhenFull() {
		return moduleConfig.getBoolean("cleanup.unload-when-full", true);
	}

	private int getInactiveTtlSeconds() {
		return moduleConfig.getInt("cleanup.inactive-ttl-seconds", 1800);
	}

	private int getRegionSizeChunks() {
		return storageConfig.getRegionSizeChunks();
	}

	private boolean shouldUnloadEmptyRegionsAfterSave() {
		return storageConfig.shouldUnloadEmptyRegionsAfterSave();
	}

	public synchronized int getMaxLoadedRegions() {
		return storageConfig.getMaxLoadedRegions();
	}

	private boolean shouldUnloadInactiveLoadedRegions() {
		return storageConfig.shouldUnloadInactiveLoadedRegions();
	}

	private int getLoadedRegionInactiveTtlSeconds() {
		return storageConfig.getLoadedRegionInactiveTtlSeconds();
	}

	private int getMaxRegionUnloadsPerCleanup() {
		return storageConfig.getMaxRegionUnloadsPerCleanup();
	}

	private String getChunkKey(Chunk chunk) {
		return RegionKeyUtil.getChunkKey(chunk);
	}

	private String getRegionIdFromChunkKey(String chunkKey) {
		return RegionKeyUtil.getRegionIdFromChunkKey(chunkKey, getRegionSizeChunks());
	}

	private File getRegionFile(String regionId) {
		return RegionKeyUtil.getRegionFile(dataRootFolder, regionId);
	}

	private static class SpawnPool {
		private int resource;
		private long lastRegenTime;

		private SpawnPool(int resource, long lastRegenTime) {
			this.resource = resource;
			this.lastRegenTime = lastRegenTime;
		}
	}

	private static class SpawnPoolSnapshot {
		private final int resource;
		private final long lastRegenTime;

		private SpawnPoolSnapshot(int resource, long lastRegenTime) {
			this.resource = resource;
			this.lastRegenTime = lastRegenTime;
		}
	}

	private static class ChunkSnapshot {
		private SpawnPoolSnapshot totalPool;
		private final Map<String, SpawnPoolSnapshot> entityPools = new HashMap<>();
		private long lastAccessTime;
	}

	private static class RegionSnapshot {
		private final Map<String, ChunkSnapshot> chunks = new HashMap<>();
	}

	private record SaveBatch(
			long generation,
			Map<String, Long> versions,
			Map<String, RegionSnapshot> snapshots,
			Map<String, Long> savedVersions
	) {
	}

	public record SpawnResult(boolean allowed, int totalBefore, int totalAfter, int entityBefore, int entityAfter) {
	}
}
