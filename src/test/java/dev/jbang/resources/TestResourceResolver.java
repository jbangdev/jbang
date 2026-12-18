package dev.jbang.resources;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import dev.jbang.BaseTest;
import dev.jbang.resources.resolvers.RenamingScriptResourceResolver;
import dev.jbang.util.Util;

public class TestResourceResolver extends BaseTest {

	@Test
	void testDirectoryWithArchiveSuffix(@TempDir Path temp) throws IOException {
		Path dir = Files.createDirectory(temp.resolve("example.JAR"));
		Files.writeString(dir.resolve("main.java"), "class main {}");
		ResourceResolver resolver = new RenamingScriptResourceResolver(null);
		ResourceRef ref = resolver.resolve(dir.toString());
		assertThat(ref, notNullValue());
		assertThat(ref.getFile().getFileName().toString(), equalTo("main.java"));
	}

	@Test
	void testScriptRenamerSkipsArchives(@TempDir Path temp) throws IOException {
		ResourceResolver resolver = new RenamingScriptResourceResolver(null);
		for (String name : new String[] { "lib.JAR", "app.War" }) {
			Path archive = Files.createFile(temp.resolve(name));
			assertThat(resolver.resolve(archive.toString()), nullValue());
		}
	}

	@Test
	void testResolveOrUnresolvableGivesTheResolvedRef(@TempDir Path temp) throws IOException {
		Path file = Files.write(temp.resolve("exists.txt"), "content".getBytes());
		ResourceResolver resolver = ResourceResolver.forResources();

		ResourceRef ref = resolver.resolveOrUnresolvable(file.toString(), true);

		assertThat(ref.isResolved(), equalTo(true));
		assertThat(ref.getUnresolvedReason().isPresent(), equalTo(false));
		assertThat(ref.getFile(), equalTo(file));
	}

	@Test
	void testResolveOrUnresolvableNeverGivesNull(@TempDir Path temp) {
		String missing = temp.resolve("no-such-file.txt").toString();
		ResourceResolver resolver = ResourceResolver.forResources();

		// a resolver in a chain says "not mine" with null
		assertThat(resolver.resolve(missing, true), nullValue());

		assertThat(resolver.resolveOrUnresolvable(missing).isResolved(), equalTo(false));

		ResourceRef ref = resolver.resolveOrUnresolvable(missing, true);
		assertThat(ref.isResolved(), equalTo(false));
		assertThat(ref.getUnresolvedReason().get(), equalTo("not found at " + missing));
		assertThat(ref.getOriginalResource(), equalTo(missing));
		assertThat(ref.exists(), equalTo(false));

		// the error names the resource and the file that JBang looked for
		ResourceNotFoundException e = assertThrows(ResourceNotFoundException.class, ref::getFile);
		assertThat(e.getMessage(), equalTo("Could not read '" + missing + "': not found at " + missing));
	}

	@Test
	void testResolveOrUnresolvableKeepsTheTrustOfResolve() {
		List<Boolean> trustedArgs = new ArrayList<>();
		ResourceResolver recording = new ResourceResolver() {
			@Override
			public ResourceRef resolve(String resource, boolean trusted) {
				trustedArgs.add(trusted);
				return null;
			}

			@Override
			public String description() {
				return "recording resolver";
			}
		};
		ResourceResolver trusting = ResourceResolver.trusting(recording);

		// TrustingResourceResolver makes resolve(String) a trusted request
		trusting.resolveOrUnresolvable("anything");
		assertThat(trustedArgs, contains(true));
	}

	@Test
	void testWrappedRefPassesOnResolvedState() {
		ResourceRef unresolved = ResourceRef.forUnresolvable("missing.java", "some reason");
		ResourceRef wrapped = new ResourceRef.WrappedResourceRef(unresolved);
		assertThat(wrapped.isResolved(), equalTo(false));
		assertThat(wrapped.getUnresolvedReason().get(), equalTo("some reason"));
	}

	@Test
	void testCandidateFilesOfASibling(@TempDir Path temp) throws IOException {
		Path dir = Files.createDirectories(temp.resolve("sub"));
		Path script = Files.write(dir.resolve("main.java"), "class main {}".getBytes());
		ResourceRef scriptRef = ResourceResolver.forResources().resolve(script.toString());
		ResourceResolver siblings = ResourceResolver.combined(scriptRef,
				ResourceResolver.trusting(ResourceResolver.forResources()));

		// next to the script first, then relative to the current folder
		assertThat(siblings.candidateFiles("other.java"),
				contains(dir.resolve("other.java"), Util.getCwd().resolve("other.java")));

		ResourceRef missing = siblings.resolveOrUnresolvable("other.java");
		assertThat(missing.getUnresolvedReason().get(), equalTo("not found at " + dir.resolve("other.java")
				+ " or " + Util.getCwd().resolve("other.java") + " (referenced from " + script + ")"));
	}

	@Test
	void testCandidateFilesHasNoDuplicates() {
		ResourceResolver twice = ResourceResolver.combined(ResourceResolver.forResources(),
				ResourceResolver.forResources());
		assertThat(twice.candidateFiles("x.txt"), contains(Util.getCwd().resolve("x.txt")));
	}

	@Test
	void testWrappedRefPassesOnCandidateFiles(@TempDir Path temp) throws IOException {
		Path script = Files.write(temp.resolve("main.java"), "class main {}".getBytes());
		ResourceRef scriptRef = ResourceResolver.forResources().resolve(script.toString());
		ResourceRef wrapped = new ResourceRef.WrappedResourceRef(scriptRef);
		assertThat(wrapped.candidateFiles("other.java"), contains(temp.resolve("other.java")));
	}

	@Test
	void testUnresolvableWithReasonNamesTheReferrer(@TempDir Path temp) throws IOException {
		Path script = Files.write(temp.resolve("main.java"), "class main {}".getBytes());
		ResourceRef scriptRef = ResourceResolver.forResources().resolve(script.toString());

		ResourceRef ref = ResourceRef.forUnresolvable("http://host/a.txt", "Could not download http://host/a.txt",
				scriptRef);
		assertThat(ref.getUnresolvedReason().get(),
				equalTo("Could not download http://host/a.txt (referenced from " + script + ")"));

		// no referrer, no addition
		ResourceRef plain = ResourceRef.forUnresolvable("x", "some reason", ResourceResolver.forResources());
		assertThat(plain.getUnresolvedReason().get(), equalTo("some reason"));
	}
}
