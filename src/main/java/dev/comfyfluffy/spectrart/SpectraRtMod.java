package dev.comfyfluffy.spectrart;

import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class SpectraRtMod implements ModInitializer {
	public static final String MOD_ID = "spectrart";
	public static final Logger LOGGER = LoggerFactory.getLogger("SpectraRT");

	@Override
	public void onInitialize() {
		// Register every setting (applying TOML file values) and write a default config on first run.
		SpectraRtConfig.ensureRegistered();
		SpectraRtConfig.saveIfMissing();
		LOGGER.info("SpectraRT initialized (common); config: {}", SpectraRtConfig.configPath());
	}
}
