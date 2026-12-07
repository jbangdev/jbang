package dev.jbang.util;

import static java.lang.System.getenv;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.jspecify.annotations.NonNull;

import dev.jbang.Cache;
import dev.jbang.ExitException;
import dev.jbang.Settings;
import dev.jbang.devkitman.*;
import dev.jbang.devkitman.jdkinstallers.FoojayJdkInstaller;
import dev.jbang.devkitman.jdkproviders.*;
import dev.jbang.devkitman.util.RemoteAccessProvider;

public class JavaUtil {

	// best approximation we can get to check if we are in a native image without
	// relying on graalvm specific classes
	static boolean inNativeImage = "runtime".equals(System.getProperty("org.graalvm.nativeimage.imagecode"));

	/** returns true if we think we are in a native image of JBang */
	public static boolean inNativeImage() {
		return inNativeImage;
	}

	@NonNull
	public static JdkManager defaultJdkManager(String... names) {
		return defaultJdkManagerBuilder(names).build();
	}

	@NonNull
	public static JdkManBuilder defaultJdkManagerBuilder(String... names) {
		return defaultJdkManagerBuilder(names != null ? Arrays.asList(names) : null, null);
	}

	@NonNull
	public static JdkManager defaultJdkManager(List<String> providers, List<String> distros) {
		return defaultJdkManagerBuilder(providers, distros).build();
	}

	@NonNull
	public static JdkManager defaultJdkManager(List<String> providers, List<String> distros, String installer) {
		return defaultJdkManagerBuilder(providers, distros, installer).build();
	}

	@NonNull
	public static JdkManBuilder defaultJdkManagerBuilder(List<String> providers, List<String> distros) {
		if (providers == null || providers.isEmpty()) {
			providers = JdkManBuilder.PROVIDERS_DEFAULT;
		}
		return (JdkManBuilder) (new JdkManBuilder())
			.provider(providers)
			.distro(distros)
			.defaultJavaVersion(Settings.getDefaultJavaVersion());
	}

	@NonNull
	public static JdkManBuilder defaultJdkManagerBuilder(List<String> providers, List<String> distros,
			String installer) {
		if (providers == null || providers.isEmpty()) {
			providers = JdkManBuilder.PROVIDERS_DEFAULT;
		}
		return (JdkManBuilder) (new JdkManBuilder())
			.provider(providers)
			.distro(distros)
			.installer(installer)
			.defaultJavaVersion(Settings.getDefaultJavaVersion());
	}

	public static class JdkManBuilder extends JdkManager.Builder {
		private final Set<String> providerNames = new LinkedHashSet<>();
		private final Set<String> distroNames = new LinkedHashSet<>();
		private String installerName;

		public static final List<String> PROVIDERS_ALL = JdkProviders.instance().allNames();
		public static final List<String> PROVIDERS_DEFAULT = JdkProviders.instance().basicNames();

		public JdkManBuilder provider(String... names) {
			return provider(names != null ? Arrays.asList(names) : null);
		}

		public JdkManBuilder provider(List<String> names) {
			if (names != null) {
				for (String providerName : names) {
					if (providerName.equals("all")) {
						providerNames.addAll(PROVIDERS_ALL);
					} else if (PROVIDERS_ALL.contains(providerName)) {
						providerNames.add(providerName);
					} else {
						Util.warnMsg("Unknown JDK provider: " + providerName);
					}
				}
			}
			return this;
		}

		public JdkManBuilder distro(String... names) {
			return distro(names != null ? Arrays.asList(names) : null);
		}

		public JdkManBuilder distro(List<String> names) {
			if (names != null) {
				distroNames.addAll(names);
			}
			return this;
		}

		public JdkManBuilder installer(String name) {
			this.installerName = name;
			return this;
		}

		public JdkManager build() {
			if (providerNames.isEmpty() && providers.isEmpty()) {
				Util.verboseMsg("No JDK providers specified, using default providers");
				provider(PROVIDERS_DEFAULT);
			}
			for (String providerName : providerNames) {
				JdkProvider provider = createProvider(providerName);
				if (provider != null) {
					if (provider.canUse()) {
						providers(provider);
					} else {
						Util.verboseMsg("JDK provider '" + providerName + "' cannot be used");
					}
				} else {
					Util.warnMsg("Unknown JDK provider: " + providerName);
				}

			}

			if (providers.isEmpty()) {
				Util.warnMsg("No JDK providers selected or available. Run with --verbose for more details.");
				Util.verboseMsg("Available JDK providers: " + PROVIDERS_ALL);
			}
			return super.build();
		}

		private JdkProvider createProvider(String providerName) {
			JdkProvider provider;
			switch (providerName) {
			case "default":
				provider = new DefaultJdkProvider(Settings.getDefaultJdkDir(),
						Settings.getCacheDir(Cache.CacheClass.jdks));
				break;
			case "jbang":
				JBangJdkProvider p = new JBangJdkProvider();
				String distros = Util.getDistro();
				if (!distroNames.isEmpty()) {
					distros = String.join(",", distroNames);
				}
				JdkInstaller installer = null;
				if (installerName != null) {
					JdkInstallers.Discovery.Config icfg = JdkInstallers.config(p, Collections.emptyMap(),
							Settings.getCacheDir(Cache.CacheClass.jdks));
					installer = JdkInstallers.instance().parseName(icfg, installerName);
					if (installer == null) {
						Util.warnMsg("Unknown JDK installer: " + installerName);
					}
				}
				if (installer == null) {
					installer = new FoojayJdkInstaller(p)
						.distros(distros)
						.remoteAccessProvider(new JBangRemoteAccessProvider());
				}
				p.installer(installer);
				provider = p;
				break;
			default:
				JdkDiscovery.Config cfg = new JdkDiscovery.Config(Settings.getCacheDir(Cache.CacheClass.jdks));
				provider = JdkProviders.instance().byName(providerName, cfg);
				if (provider == null) {
					Util.warnMsg("Unknown JDK provider: " + providerName);
				}
				break;
			}
			return provider;
		}
	}

	static class JBangRemoteAccessProvider implements RemoteAccessProvider {
		@Override
		public Path downloadFromUrl(String url) throws IOException {
			return NetUtil.downloadAndCacheFile(url);
		}
	}

	/**
	 * Returns the Path to JAVA_HOME
	 * 
	 * @return A Path pointing to JAVA_HOME or null if it isn't defined
	 */
	public static Path getJdkHome() {
		if (getenv("JAVA_HOME") != null) {
			return Paths.get(getenv("JAVA_HOME"));
		} else {
			return null;
		}
	}

	private static final Pattern javaVersionPattern = Pattern.compile("\"([^\"]+)\"");

	public static String parseJavaOutput(String output) {
		if (output != null) {
			Matcher m = javaVersionPattern.matcher(output);
			if (m.find() && m.groupCount() == 1) {
				return m.group(1);
			}
		}
		return null;
	}

	public static int parseJavaVersion(String version) {
		if (version != null) {
			try {
				String[] nums = version.split("[-.+]");
				String num = nums.length > 1 && nums[0].equals("1") ? nums[1] : nums[0];
				return Integer.parseInt(num);
			} catch (NumberFormatException ex) {
				// Ignore
			}
		}
		return 0;
	}

	public static boolean isOpenVersion(String version) {
		return version.endsWith("+");
	}

	public static boolean satisfiesRequestedVersion(String rv, int v) {
		if (rv == null) {
			return true;
		}
		int reqVer = minRequestedVersion(rv);
		return satisfiesRequestedVersion(reqVer, isOpenVersion(rv), v);
	}

	public static boolean satisfiesRequestedVersion(int reqVer, boolean open, int v) {
		if (reqVer <= 0) {
			return true;
		}
		if (open) {
			return v >= reqVer;
		} else {
			return v == reqVer;
		}
	}

	public static int minRequestedVersion(String rv) {
		return Integer.parseInt(isOpenVersion(rv) ? rv.substring(0, rv.length() - 1) : rv);
	}

	public static boolean checkRequestedVersion(String rv) {
		if (!isRequestedVersion(rv)) {
			throw new IllegalArgumentException(
					"Invalid JAVA version, should be a number optionally followed by a plus sign");
		}
		return true;
	}

	public static boolean isRequestedVersion(String rv) {
		return rv.matches("\\d+[+]?");
	}

	public static int getCurrentMajorJavaVersion() {
		return parseJavaVersion(System.getProperty("java.version"));
	}

	/**
	 * Foojay distro name for GraalVM Community Edition.
	 */
	public static final String GRAALVM_CE_DISTRO = "graalvm_ce";

	/**
	 * Returns true if the given installed JDK has native-image support, either by
	 * checking the filesystem or the JDK's tags.
	 */
	public static boolean hasNativeImage(Jdk.@NonNull InstalledJdk jdk) {
		String niName = Util.isWindows() ? "native-image.cmd" : "native-image";
		return Files.exists(jdk.home().resolve("bin").resolve(niName))
				|| jdk.tags().contains(Jdk.Default.Tags.Native.name());
	}

	/**
	 * Scans the given manager for an installed GraalVM JDK matching the requested
	 * Java version, and installs one (using the graalvm_ce foojay distro) if none
	 * is found.
	 *
	 * @param manager     the JDK manager to search and register into
	 * @param javaVersion the requested Java version string ("21", "21+", or null
	 *                    for default)
	 * @return an installed JDK that has native-image
	 */
	public static Jdk.InstalledJdk findOrInstallGraalVmJdk(@NonNull JdkManager manager,
			String javaVersion) {
		int majorVersion = javaVersion != null ? minRequestedVersion(javaVersion)
				: JdkManager.DEFAULT_JAVA_VERSION;
		boolean open = javaVersion == null || isOpenVersion(javaVersion);

		// First scan all installed JDKs from the manager for one with native-image.
		Optional<Jdk.InstalledJdk> existing = manager.listInstalledJdks()
			.stream()
			.filter(jdk -> satisfiesRequestedVersion(majorVersion, open, jdk.majorVersion()))
			.filter(jdk -> hasNativeImage(jdk))
			.findFirst();
		if (existing.isPresent()) {
			Util.verboseMsg("Found GraalVM JDK with native-image: " + existing.get());
			return existing.get();
		}

		// None found — install GraalVM CE via foojay.
		Util.infoMsg("native-image not found. Installing GraalVM CE " + majorVersion + "...");
		JBangJdkProvider graalvmProvider = new JBangJdkProvider();
		FoojayJdkInstaller foojayInstaller = new FoojayJdkInstaller(graalvmProvider)
			.distros(GRAALVM_CE_DISTRO)
			.remoteAccessProvider(new JBangRemoteAccessProvider());
		graalvmProvider.installer(foojayInstaller);

		Jdk.AvailableJdk available = graalvmProvider.getAvailableByVersion(majorVersion, open);
		if (available == null) {
			throw new ExitException(1, "Could not find GraalVM CE " + majorVersion
					+ " to install. Please set GRAALVM_HOME to point to an existing GraalVM JDK.");
		}
		return graalvmProvider.install(available);
	}

	public static String resolveInJavaHome(@NonNull String cmd, @NonNull Jdk jdk) {
		if (jdk.isInstalled()) {
			Path jdkHome = ((Jdk.InstalledJdk) jdk).home();
			if (Util.isWindows()) {
				cmd = cmd + ".exe";
			}
			return jdkHome.resolve("bin").resolve(cmd).toAbsolutePath().toString();
		}
		return cmd;
	}

	public static Optional<Integer> resolveJavaVersionFromPath(Path home) {
		return resolveJavaVersionStringFromPath(home).map(JavaUtil::parseJavaVersion);
	}

	public static Optional<String> resolveJavaVersionStringFromPath(Path home) {
		Optional<String> res = readJavaVersionStringFromReleaseFile(home);
		if (!res.isPresent()) {
			res = readJavaVersionStringFromJavaCommand(home);
		}
		return res;
	}

	public static Optional<String> readJavaVersionStringFromReleaseFile(Path home) {
		try (Stream<String> lines = Files.lines(home.resolve("release"))) {
			return lines
				.filter(l -> l.startsWith("JAVA_VERSION=") || l.startsWith("JAVA_RUNTIME_VERSION="))
				.map(JavaUtil::parseJavaOutput)
				.findAny();
		} catch (IOException e) {
			Util.verboseMsg("Unable to read 'release' file in path: " + home);
			return Optional.empty();
		}
	}

	public static Optional<String> readJavaVersionStringFromJavaCommand(Path home) {
		Optional<String> res;
		Path javaCmd = Util.searchPath("java", home.resolve("bin").toString());
		if (javaCmd != null) {
			String output = Util.runCommand(javaCmd.toString(), "-version");
			res = Optional.ofNullable(parseJavaOutput(output));
		} else {
			res = Optional.empty();
		}
		if (!res.isPresent()) {
			Util.verboseMsg("Unable to obtain version from: '" + javaCmd + " -version'");
		}
		return res;
	}

	/**
	 * Method takes the given path which might point to a Java home directory or to
	 * the `jre` directory inside it and makes sure to return the path to the actual
	 * home directory.
	 */
	public static Path jre2jdk(Path jdkHome) {
		// Detect if the current JDK is a JRE and try to find the real home
		if (!Files.isRegularFile(jdkHome.resolve("release"))) {
			Path jh = jdkHome.toAbsolutePath();
			try {
				jh = jh.toRealPath();
			} catch (IOException e) {
				// Ignore error
			}
			if (jh.endsWith("jre") && Files.isRegularFile(jh.getParent().resolve("release"))) {
				jdkHome = jh.getParent();
			}
		}
		return jdkHome;
	}

	/**
	 * Combines two requested Java versions ("N" means exactly N, "N+" means N or
	 * higher) into the one that satisfies both, e.g. 17+ and 21 give 21, 17+ and
	 * 21+ give 21+. Returns null if no version satisfies both, e.g. 17 and 21.
	 */
	public static String combineRequestedVersions(String current, String next) {
		if (current == null) {
			return next;
		}
		if (next == null) {
			return current;
		}
		int c = minRequestedVersion(current);
		int n = minRequestedVersion(next);
		boolean currentOpen = isOpenVersion(current);
		boolean nextOpen = isOpenVersion(next);
		if (currentOpen && nextOpen) {
			return c >= n ? current : next;
		} else if (currentOpen) {
			return n >= c ? next : null;
		} else if (nextOpen) {
			return c >= n ? current : null;
		} else {
			return c == n ? current : null;
		}
	}
}
