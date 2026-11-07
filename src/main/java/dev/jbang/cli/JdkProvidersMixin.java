package dev.jbang.cli;

import java.util.ArrayList;
import java.util.List;

import org.aesh.command.option.Option;
import org.aesh.command.option.OptionList;
import org.aesh.command.option.OptionVisibility;

import dev.jbang.cli.completion.JdkProviderCompleter;
import dev.jbang.devkitman.JdkManager;
import dev.jbang.util.JavaUtil;

public class JdkProvidersMixin {

	@OptionList(name = "jdk-providers", valueSeparator = ',', helpGroup = "JDK options", completer = JdkProviderCompleter.class, description = "Use the given providers to manage JDKs. Valid providers: current, default, javahome, path, linked, jbang, linux, mac, mise, multihome, scoop, sdkman, windows, all")
	List<String> jdkProviders;

	@OptionList(name = "jdk-distros", valueSeparator = ',', helpGroup = "JDK options", description = "Use the given distributions to install new JDKs (default: temurin,aoj). The full list of distributions is provided by Foojay (https://api.foojay.io).")
	List<String> jdkDistros;

	@Option(name = "jdk-installer", visibility = OptionVisibility.HIDDEN, description = "Use the given installer to install new JDKs")
	String jdkInstaller;

	private JdkManager jdkMan;

	public List<String> getJdkProviders() {
		return jdkProviders;
	}

	public JdkManager getJdkManager() {
		if (jdkMan == null) {
			jdkMan = JavaUtil.defaultJdkManager(jdkProviders, jdkDistros, jdkInstaller);
		}
		return jdkMan;
	}

	public List<String> opts() {
		List<String> opts = new ArrayList<>();
		if (jdkProviders != null) {
			opts.add("--jdk-providers");
			opts.add(String.join(",", jdkProviders));
		}
		if (jdkDistros != null) {
			opts.add("--jdk-distros");
			opts.add(String.join(",", jdkDistros));
		}
		if (jdkInstaller != null) {
			opts.add("--jdk-installer");
			opts.add(jdkInstaller);
		}
		return opts;
	}
}
