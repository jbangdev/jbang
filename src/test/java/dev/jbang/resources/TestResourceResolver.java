package dev.jbang.resources;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.not;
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

public class TestResourceResolver extends BaseTest {

	@Test
	void testResolveOrUnresolvableGivesTheResolvedRef(@TempDir Path temp) throws IOException {
		Path file = Files.write(temp.resolve("exists.txt"), "content".getBytes());
		ResourceResolver resolver = ResourceResolver.forResources();

		ResourceRef ref = resolver.resolveOrUnresolvable(file.toString(), true);

		assertThat(ref, not(instanceOf(ResourceRef.UnresolvableResourceRef.class)));
		assertThat(ref.getFile(), equalTo(file));
	}

	@Test
	void testResolveOrUnresolvableNeverGivesNull(@TempDir Path temp) {
		String missing = temp.resolve("no-such-file.txt").toString();
		ResourceResolver resolver = ResourceResolver.forResources();

		// a resolver in a chain says "not mine" with null
		assertThat(resolver.resolve(missing, true), nullValue());

		assertThat(resolver.resolveOrUnresolvable(missing), instanceOf(ResourceRef.UnresolvableResourceRef.class));

		ResourceRef ref = resolver.resolveOrUnresolvable(missing, true);
		assertThat(ref, instanceOf(ResourceRef.UnresolvableResourceRef.class));
		assertThat(ref.getOriginalResource(), equalTo(missing));
		assertThat(ref.exists(), equalTo(false));

		// the error names the resource and the resolver that could not resolve it
		ResourceNotFoundException e = assertThrows(ResourceNotFoundException.class, ref::getFile);
		assertThat(e.getMessage(), containsString(missing));
		assertThat(e.getMessage(), containsString("not resolvable from " + resolver.description()));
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
}
