package net.tfminecraft.vehicleframework;

import java.io.File;
import java.util.Locale;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import net.tfminecraft.coreprotect.CoreProtect;
import net.tfminecraft.coreprotect.CoreProtectAPI;
import net.tfminecraft.vehicleframework.api.OwnershipIdentity;
import net.tfminecraft.vehicleframework.cache.Cache;
import net.tfminecraft.vehicleframework.database.LogWriter;
import net.tfminecraft.vehicleframework.database.PersistenceLog;
import net.tfminecraft.vehicleframework.database.StorageLog;
import net.tfminecraft.vehicleframework.database.VehiclePersistence;
import net.tfminecraft.vehicleframework.database.VehicleRepository;
import net.tfminecraft.vehicleframework.database.VehicleSqliteBackup;
import net.tfminecraft.vehicleframework.loaders.AmmunitionLoader;
import net.tfminecraft.vehicleframework.loaders.ConfigLoader;
import net.tfminecraft.vehicleframework.loaders.FuelLoader;
import net.tfminecraft.vehicleframework.loaders.TrainsLoader;
import net.tfminecraft.vehicleframework.loaders.PlayerSkinLoader;
import net.tfminecraft.vehicleframework.loaders.VehicleLoader;
import net.tfminecraft.vehicleframework.loaders.WeaponTemplateLoader;
import net.tfminecraft.vehicleframework.loaders.ArmorTemplateLoader;
import net.tfminecraft.vehicleframework.loaders.DeathTemplateLoader;
import net.tfminecraft.vehicleframework.managers.CommandManager;
import net.tfminecraft.vehicleframework.managers.StorageLogListener;
import net.tfminecraft.vehicleframework.managers.VehicleManager;
import net.tfminecraft.vehicleframework.ownership.CharacterLookup;
import net.tfminecraft.vehicleframework.ownership.OwnershipMode;
import net.tfminecraft.vehicleframework.protocol.VehiclePacketListener;
import org.bstats.bukkit.Metrics;
import net.tfminecraft.vehicleframework.util.BlastDebrisListener;
import net.tfminecraft.vehicleframework.util.LogFileWriter;
import net.tfminecraft.vehicleframework.util.MythicMobsIntegration;
import net.tfminecraft.vehicleframework.util.TabCompletion;
import net.tfminecraft.vehicleframework.tracks.TrackBuildAnimator;
import net.tfminecraft.vehicleframework.tracks.TrainCollisionWarning;
import net.tfminecraft.vehicleframework.tracks.TrainSpaceHighlight;
import net.tfminecraft.vehicleframework.tracks.TrackDisplayManager;
import net.tfminecraft.vehicleframework.tracks.TrackLog;
import net.tfminecraft.vehicleframework.tracks.RecorderLog;
import net.tfminecraft.vehicleframework.tracks.CargoDockListener;
import net.tfminecraft.vehicleframework.tracks.DockRegistry;
import net.tfminecraft.vehicleframework.tracks.TrackRegistry;
import net.tfminecraft.vehicleframework.tracks.TrainGhosts;
import net.tfminecraft.vehicleframework.tracks.TrackToolListener;
import net.tfminecraft.vehicleframework.vehicles.controller.GroundEngineLog;
import net.tfminecraft.vehicleframework.vehicles.handlers.TrainHandler;
import net.tfminecraft.vehicleframework.vehicles.handlers.train.DeckListener;
import net.tfminecraft.vehicleframework.util.Texts;

public class VehicleFramework extends JavaPlugin{
	
	public static VehicleFramework plugin;
	
	private static LogWriter log;
	private final CommandManager commandManager = new CommandManager();
	private final static VehicleManager vehicleManager = new VehicleManager();
	
	private final ConfigLoader configLoader = new ConfigLoader();
	private final TrainsLoader trainsLoader = new TrainsLoader();
	private final AmmunitionLoader ammunitionLoader = new AmmunitionLoader();
	private final VehicleLoader vehicleLoader = new VehicleLoader();
	private final WeaponTemplateLoader weaponTemplateLoader = new WeaponTemplateLoader();
	private final ArmorTemplateLoader armorTemplateLoader = new ArmorTemplateLoader();
	private final DeathTemplateLoader deathTemplateLoader = new DeathTemplateLoader();
	private final FuelLoader fuelLoader = new FuelLoader();
	private static VehicleRepository vehicleRepository;
	private static TrackRegistry trackRegistry;
	private static TrackDisplayManager trackDisplayManager;
	private static VehiclePacketListener packetListener;
	private String ownershipValue = "";
	
	@Override
	public void onEnable() {
		Bukkit.getLogger().info("Initializing VF");
		printBanner();
		plugin = this;
		trackRegistry = new TrackRegistry(getDataFolder());
		trackRegistry.writeInBackground();
		trackRegistry.onRebuilt(TrainHandler::retrackTrains);
		trackRegistry.onJunctionOccupied(TrainHandler::junctionOccupied);
		trackRegistry.occupiedBy(TrainHandler::anyTrainOn);
		log = new LogWriter(getDataFolder());
		VFLogger.info("Running checks...");
		createFolders();
		openSqlite();
		if (vehicleRepository == null) {
			getServer().getPluginManager().disablePlugin(this);
			return;
		}
		createConfigs();
		loadConfigs();
		configureOwnership();
		Cache.applyTrackDisplayStyle();
		VFLogger.info("Starting systems...");
		registerListeners();
		startManagers();
		setPlugins();
		if (trackDisplayManager != null) {
			trackDisplayManager.spawnLoadedChunks();
		}
		VFLogger.info("Setup complete!");
		int pluginId = 26823; // Replace with your actual bStats plugin ID
		Metrics metrics = new Metrics(this, pluginId);
	}
	@Override
	public void onDisable() {
		try {
			disable();
		} finally {
			// Write out the last lines of the plugin's log files, even if disabling failed.
			LogFileWriter.shutdown();
		}
	}

	private void disable() {
		PersistenceLog.append("DISABLE_BEGIN");
		if (trackDisplayManager != null) {
			TrackBuildAnimator.finishAll();
			trackDisplayManager.despawnAll();
			TrainSpaceHighlight.clearAll();
		}
		TrainCollisionWarning.clear();
		TrainGhosts.convertAll(vehicleManager);
		TrainGhosts.saveAll();
		vehicleManager.leaveAirborne();
		vehicleManager.unloadAll();
		if (trackRegistry != null) {
			trackRegistry.close();
		}
		VehiclePersistence.shutdownAsync();
		VehiclePersistence persistence = VehiclePersistence.current();
		if (persistence != null) {
			persistence.checkpointWal(true);
			persistence.vacuumIntoBackup();
		}
		closeVehicleRepository();
		Cache.removeLights();
		Cache.removeProjectiles();
	}
	public void registerListeners() {
		getServer().getPluginManager().registerEvents(vehicleManager, this);
		getServer().getPluginManager().registerEvents(vehicleManager.getOwnershipManager(), this);
		getServer().getPluginManager().registerEvents(vehicleManager.getSeatReturn(), this);
		getServer().getPluginManager().registerEvents(vehicleManager.getSpawnManager(), this);
		getServer().getPluginManager().registerEvents(vehicleManager.getRepairManager(), this);
		getServer().getPluginManager().registerEvents(new TrackToolListener(), this);
		getServer().getPluginManager().registerEvents(new CargoDockListener(), this);
		getServer().getPluginManager().registerEvents(new DeckListener(), this);
		getServer().getPluginManager().registerEvents(new StorageLogListener(), this);
		getServer().getPluginManager().registerEvents(new BlastDebrisListener(), this);
		trackDisplayManager = new TrackDisplayManager();
		getServer().getPluginManager().registerEvents(trackDisplayManager, this);
		
		getCommand(commandManager.cmd1).setExecutor(commandManager);
		getCommand(commandManager.cmd1).setTabCompleter(new TabCompletion());
		
		VehiclePacketListener listener = new VehiclePacketListener(vehicleManager);
		packetListener = listener;
		listener.register();
	}
	/** Reads the identity mode once; a reload does not change it. */
	void configureOwnership() {
		String value = configLoader.readOwnershipIdentity(new File(getDataFolder(), "config.yml"));
		ownershipValue = normalised(value);
		boolean characters = getServer().getPluginManager().getPlugin(OwnershipMode.CHARACTER_PLUGIN) != null;
		if (OwnershipMode.configure(value, characters) == OwnershipIdentity.CHARACTERS) {
			CharacterLookup.probe();
		}
	}

	public void startManagers() {
		DockRegistry.load(getDataFolder());
		TrainGhosts.restore();
		vehicleManager.start();
	}
	public static VehicleRepository getVehicleRepository() {
		return vehicleRepository;
	}

	private void openSqlite() {
		File liveFile = new File(getDataFolder(), "data/vehicles.db");
		File backupDir = VehicleSqliteBackup.backupDir(getDataFolder());
		try {
			vehicleRepository = VehicleRepository.openWithRestore(liveFile, backupDir);
		} catch (Exception ex) {
			vehicleRepository = null;
			VFLogger.log("Failed to open SQLite vehicles.db; VehicleFramework cannot start. " + ex.getMessage());
		}
	}

	private static void closeVehicleRepository() {
		if (vehicleRepository == null) {
			return;
		}
		try {
			vehicleRepository.close();
		} catch (Exception ex) {
			VFLogger.log("Failed to close SQLite vehicles.db: " + ex.getMessage());
		} finally {
			vehicleRepository = null;
		}
	}

	public void createFolders() {
		if (!getDataFolder().exists()) getDataFolder().mkdir();
		File subFolder = new File(getDataFolder(), "data");
		if(!subFolder.exists()) subFolder.mkdir();
		subFolder = new File(getDataFolder(), "data/tracks");
		if(!subFolder.exists()) subFolder.mkdir();
		subFolder = new File(getDataFolder(), "data/backups");
		if(!subFolder.exists()) subFolder.mkdir();
		subFolder = new File(getDataFolder(), "vehicles");
		if(!subFolder.exists()) subFolder.mkdir();
		subFolder = new File(getDataFolder(), "ammunition");
		if(!subFolder.exists()) subFolder.mkdir();
		subFolder = new File(getDataFolder(), "templates");
		if(!subFolder.exists()) subFolder.mkdir();
		subFolder = new File(getDataFolder(), "templates/weapons");
		if(!subFolder.exists()) subFolder.mkdir();
		subFolder = new File(getDataFolder(), "templates/armor");
		if(!subFolder.exists()) subFolder.mkdir();
		subFolder = new File(getDataFolder(), "templates/roles");
		if(!subFolder.exists()) subFolder.mkdir();
		subFolder = new File(getDataFolder(), "templates/death");
		if(!subFolder.exists()) subFolder.mkdir();
	}
	public void loadConfigs() {
		configLoader.load(new File(getDataFolder(), "config.yml"));
		Texts.load(this);
		trainsLoader.load(new File(getDataFolder(), "trains.yml"));
		VFLogger.info("Loading fuel...");
		fuelLoader.reload(new File(getDataFolder(), "fuel.yml"));
		weaponTemplateLoader.clear();
		VFLogger.info("Loading weapon templates...");
		weaponTemplateLoader.loadFolder(new File(getDataFolder(), "templates/weapons"));
		armorTemplateLoader.clear();
		VFLogger.info("Loading armor templates...");
		armorTemplateLoader.loadArmorFolder(new File(getDataFolder(), "templates/armor"));
		VFLogger.info("Loading role templates...");
		armorTemplateLoader.loadRoleFolder(new File(getDataFolder(), "templates/roles"));
		deathTemplateLoader.clear();
		VFLogger.info("Loading death templates...");
		deathTemplateLoader.loadFolder(new File(getDataFolder(), "templates/death"));
		File folder = new File(getDataFolder(), "vehicles");
		VFLogger.info("Loading vehicles...");
		vehicleLoader.reload(folder);
		loadPlayerSkins();
		
    	folder = new File(getDataFolder(), "ammunition");
		VFLogger.info("Loading ammunition...");
		ammunitionLoader.reload(folder);
		GroundEngineLog.configure(Cache.groundEngineLogging, Cache.wipeLog, getDataFolder());
		TrackLog.configure(Cache.debugLogging, Cache.debugLogging, getDataFolder());
		PersistenceLog.configure(Cache.persistenceLogging, getDataFolder());
		RecorderLog.configure(Cache.debugLogging, getDataFolder());
		StorageLog.configure(Cache.storageLogging, getDataFolder());
		if (trackRegistry != null) {
			TrackBuildAnimator.finishAll();
			trackRegistry.loadFromDisk();
		}
	}
	
	public void createConfigs() {
		String[] files = {
				"config.yml",
				"trains.yml",
				"fuel.yml",
				"templates/weapons/gun_turret.yml",
				"templates/weapons/aa_turret.yml",
				"templates/weapons/naval_cannon.yml",
				"templates/weapons/flak_cannon.yml",
				"templates/weapons/autocannon.yml",
				"templates/armor/wooden.yml",
				"templates/armor/airship.yml",
				"templates/armor/armored.yml",
				"templates/armor/aircraft.yml",
				"templates/armor/emplacement.yml",
				"templates/armor/wagon.yml",
				"templates/roles/roles.yml",
				"templates/death/explode_small.yml",
				"templates/death/explode_medium.yml",
				"templates/death/explode_large.yml",
				"templates/death/ship.yml"
				};
		for(String s : files) {
			File newConfigFile = new File(getDataFolder(), s);
	        if (!newConfigFile.exists()) {
	        	newConfigFile.getParentFile().mkdirs();
	            saveResource(s, false);
	        }
		}
	}

	public void setPlugins() {
		Plugin plugin = getServer().getPluginManager().getPlugin("CoreProtect");

		if (plugin != null && plugin.isEnabled() && plugin instanceof CoreProtect) {
			Cache.coreProtect = true;
			VFLogger.info("Detected CoreProtect, hooking on");
		}
		if (Bukkit.getPluginManager().isPluginEnabled("MythicMobs")) {
			getServer().getPluginManager().registerEvents(new MythicMobsIntegration(), this);
			VFLogger.info("MythicMobs integration enabled.");
		}
	}

	public static CoreProtectAPI getCoreProtect() {
        Plugin coreProtect = plugin.getServer().getPluginManager().getPlugin("CoreProtect");

        // Check that CoreProtect is loaded
        if (coreProtect == null || !(coreProtect instanceof CoreProtect)) {
            return null;
        }

        // Check that the API is enabled
        CoreProtectAPI CoreProtect = ((CoreProtect) coreProtect).getAPI();
        if (CoreProtect.isEnabled() == false) {
            return null;
        }

        // Check that a compatible version of the API is loaded
        if (CoreProtect.APIVersion() < 10) {
            return null;
        }

        return CoreProtect;
	}

	public static VehicleFramework getInstance() {
		return plugin;
	}

	/** Re-reads player-skins.yml into the loaded vehicles; spawned vehicles stay loaded. */
	public PlayerSkinLoader.Result loadPlayerSkins() {
		PlayerSkinLoader.Result result = PlayerSkinLoader.apply(
				new File(getDataFolder(), PlayerSkinLoader.FILE_NAME), VehicleLoader.get());
		VFLogger.info("Loaded " + result.loaded + " player vehicle skin(s)"
				+ (result.skipped > 0 ? ", skipped " + result.skipped : ""));
		return result;
	}

	public void reload() {
		PersistenceLog.append("RELOAD_BEGIN loaded=" + vehicleManager.get().size());
		VehiclePersistence.flushAsync();
		vehicleManager.unloadAll();
		vehicleManager.getSpawnManager().save();
		Cache.removeLights();
		Cache.removeProjectiles();
		loadConfigs();
		warnIfOwnershipChanged();
		vehicleManager.reload();
		if (trackDisplayManager != null) {
			trackDisplayManager.reloadSwitches();
		}
		PersistenceLog.append("RELOAD_END pendingSpawns cycle=" + PersistenceLog.spawnCycle());
	}
	
	private void warnIfOwnershipChanged() {
		String value = normalised(configLoader.readOwnershipIdentity(new File(getDataFolder(), "config.yml")));
		if (!value.equals(ownershipValue)) {
			VFLogger.log(OwnershipMode.CONFIG_KEY + " is read at startup only; ownership stays "
					+ OwnershipMode.identity().name().toLowerCase(Locale.ROOT) + " until a restart.");
		}
	}

	private static String normalised(String value) {
		return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
	}

	//Access we dont need static variables all over the place:
	public static TrackRegistry getTrackRegistry() {
		return trackRegistry;
	}

	public static TrackDisplayManager getTrackDisplayManager() {
		return trackDisplayManager;
	}

	public static VehicleManager getVehicleManager() {
		return vehicleManager;
	}

	public static VehiclePacketListener getPacketListener() {
		return packetListener;
	}

	public static LogWriter getLog() {
		return log;
	}

	public void printBanner() {
		Bukkit.getLogger().info("-------------------------------------------------------------------------------------------------------------------------------------------------");
		Bukkit.getLogger().info(" __   __            _          _                 _                 ___                                                                     _     ");
		Bukkit.getLogger().info(" \\ \\ / /    ___    | |_       (_)      __       | |      ___      | __|     _ _    __ _     _ __      ___    __ __ __    ___       _ _    | |__  ");
		Bukkit.getLogger().info("  \\ V /    / -_)   | ' \\      | |     / _|      | |     / -_)     | _|     | '_|  / _` |   | '  \\    / -_)   \\ V  V /   / _ \\     | '_|   | / /  ");
		Bukkit.getLogger().info("  _\\_/_    \\___|   |_||_|    _|_|_    \\__|_    _|_|_    \\___|    _|_|_    _|_|_   \\__,_|   |_|_|_|   \\___|    \\_/\\_/    \\___/    _|_|_    |_\\_\\  ");
		Bukkit.getLogger().info("_| \"\"\"\"| _|\"\"\"\"\"| _|\"\"\"\"\"| _|\"\"\"\"\"| _|\"\"\"\"\"| _|\"\"\"\"\"| _|\"\"\"\"\"| _| \"\"\"\" | _|\"\"\"\"\"| _|\"\"\"\"\"| _|\"\"\"\"\"| _|\"\"\"\"\"| _|\"\"\"\"\"|  _|\"\"\"\"\"| _|\"\"\"\"\"| _|\"\"\"\"\"| ");
		Bukkit.getLogger().info(" `-0-0-'  `-0-0-'  `-0-0-'  `-0-0-'  `-0-0-'  `-0-0-'  `-0-0-'  `-0-0-'  `-0-0-'  `-0-0-'  `-0-0-'  `-0-0-'  `-0-0-'   `-0-0-'  `-0-0-'  `-0-0-' ");
		Bukkit.getLogger().info("------------------------------------------------------------------by drefvelin-------------------------------------------------------------------");
	}
}
