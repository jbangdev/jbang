package dev.jbang.dependencies;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.aether.util.version.GenericVersionScheme;
import org.eclipse.aether.version.InvalidVersionSpecificationException;
import org.eclipse.aether.version.Version;
import org.eclipse.aether.version.VersionConstraint;
import org.eclipse.aether.version.VersionScheme;
import org.junit.jupiter.api.Test;

/**
 * Verifies that the -alpha sentinel bounds used by formatVersion for Gradle .+
 * ranges match Gradle's prefix semantics: include pre-release builds of the
 * prefix, exclude pre-release builds of the next segment.
 */
class VersionRangeContainmentTest {

	private final VersionScheme scheme = new GenericVersionScheme();

	private VersionConstraint parse(String range) throws InvalidVersionSpecificationException {
		return scheme.parseVersionConstraint(range);
	}

	private Version v(String version) throws InvalidVersionSpecificationException {
		return scheme.parseVersion(version);
	}

	private void assertIn(VersionConstraint c, String version) throws InvalidVersionSpecificationException {
		assertTrue(c.containsVersion(v(version)), version + " should be in " + c);
	}

	private void assertOut(VersionConstraint c, String version) throws InvalidVersionSpecificationException {
		assertFalse(c.containsVersion(v(version)), version + " should NOT be in " + c);
	}

	@Test
	void gradlePrefix10_4_plusContainment() throws InvalidVersionSpecificationException {
		// 10.4.+ → [10.4-alpha,10.5-alpha)
		VersionConstraint c = parse("[10.4-alpha,10.5-alpha)");

		// should include release and patch builds of 10.4
		assertIn(c, "10.4.0");
		assertIn(c, "10.4.9");
		assertIn(c, "10.4.0.Final");

		// should include pre-release builds of 10.4 (RC, beta, alpha)
		assertIn(c, "10.4.0-RC1");
		assertIn(c, "10.4.0.Beta1");
		assertIn(c, "10.4.0-alpha1");

		// should exclude every 10.5 variant including pre-releases
		assertOut(c, "10.5-SNAPSHOT");
		assertOut(c, "10.5.0-M1");
		assertOut(c, "10.5.0-alpha0");
		assertOut(c, "10.5.0.Beta1");
		assertOut(c, "10.5.0");

		// should exclude every 10.3 variant
		assertOut(c, "10.3.9");
	}

	@Test
	void gradlePrefix1_plusContainment() throws InvalidVersionSpecificationException {
		// 1.+ → [1-alpha,2-alpha)
		VersionConstraint c = parse("[1-alpha,2-alpha)");

		assertIn(c, "1.0.0");
		assertIn(c, "1.9.9");
		assertIn(c, "1.0.0-RC1");

		assertOut(c, "2.0.0");
		assertOut(c, "2.0.0-alpha1");
		assertOut(c, "2-SNAPSHOT");
		assertOut(c, "0.9.9");
	}

	@Test
	void naiveBoundsWouldIncludeWrongPreReleases() throws InvalidVersionSpecificationException {
		// Prove that [10.4,10.5) (without -alpha) would wrongly include 10.5-SNAPSHOT.
		// This documents WHY we use -alpha sentinels.
		VersionConstraint naive = parse("[10.4,10.5)");
		assertTrue(naive.containsVersion(v("10.5-SNAPSHOT")),
				"[10.4,10.5) includes 10.5-SNAPSHOT — this is the bug the -alpha sentinels fix");
	}
}
