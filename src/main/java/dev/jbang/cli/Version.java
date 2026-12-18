package dev.jbang.cli;

import java.io.IOException;

import org.aesh.command.CommandDefinition;
import org.aesh.command.option.Option;

import dev.jbang.ExitException;
import dev.jbang.Settings;
import dev.jbang.dependencies.ArtifactResolver;
import dev.jbang.util.JavaUtil;
import dev.jbang.util.Util;
import dev.jbang.util.VersionChecker;

@CommandDefinition(name = "version", description = "Display version info.")
public class Version extends BaseCommand {

	@Option(name = "check", hasValue = false, description = "Check if a new version of jbang is available")
	boolean checkForUpdate;

	@Option(name = "update", hasValue = false, description = "Update jbang to the latest version")
	boolean update;

	@Option(name = "force", hasValue = false, description = "With --update: re-install even if already up-to-date")
	boolean force;

	@Override
	public Integer doCall() {
		if (update) {
			if (VersionChecker.updateOrInform(force)) {
				try {
					App.AppInstall.installJBang(true);
					Util.infoMsg("jbang updated.");
				} catch (IOException e) {
					throw new ExitException(ExitException.EXIT_INTERNAL_ERROR, "Could not install command", e);
				}
			}
		} else if (checkForUpdate) {
			System.out.println(Util.getJBangVersion());
			VersionChecker.checkNowAndInform();
		} else {
			System.out.println(Util.getJBangVersion());
		}

		if (isVerbose()) {
			System.err.println("Cache: " + Settings.getCacheDir());
			System.err.println("Config: " + Settings.getConfigDir());
			System.err.println("Repository: " + ArtifactResolver.getLocalMavenRepo());
			System.err
				.println("Java: " + System.getProperty("java.home") + " [" + System.getProperty("java.version") + "]");
			System.err.println("OS: " + Util.getOS());
			System.err.println("Arch: " + Util.getArch());
			System.err.println("Shell: " + Util.getShell());
			System.err.println("Native Image: " + JavaUtil.inNativeImage());
		}

		if (update) {
			String cmdLauncherUpdate = App.AppInstall.cmdLauncherUpdateCommand();
			if (cmdLauncherUpdate != null) {
				System.out.println(cmdLauncherUpdate);
				return ExitException.EXIT_EXECUTE;
			}
		}

		return ExitException.EXIT_OK;
	}
}
