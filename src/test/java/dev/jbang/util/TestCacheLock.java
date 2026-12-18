package dev.jbang.util;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.abort;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeoutException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

public class TestCacheLock {

	@TempDir
	Path tempDir;

	@Test
	void testLockFileIsNextToTheEntry() throws IOException {
		Path entry = tempDir.resolve("jars").resolve("app.java.1234");
		try (CacheLock lock = CacheLock.acquire(entry)) {
			Path lockFile = tempDir.toRealPath().resolve("jars").resolve("app.java.1234.lock");
			assertThat(CacheLock.lockFile(entry), equalTo(lockFile));
			assertThat(Files.isRegularFile(lockFile), is(true));
		}
	}

	@Test
	void testSameThreadCanLockAgain() throws Exception {
		Path entry = tempDir.resolve("entry");
		CompletableFuture<Void> other;
		try (CacheLock outer = CacheLock.acquire(entry)) {
			try (CacheLock inner = CacheLock.acquire(entry)) {
				// no deadlock, and no OverlappingFileLockException
			}
			// the outer lock is still held
			other = acquireAsync(entry);
			assertThrows(TimeoutException.class, () -> other.get(300, MILLISECONDS));
		}
		other.get(30, SECONDS);
	}

	@Test
	void testOtherThreadWaits() throws Exception {
		Path entry = tempDir.resolve("entry");
		CompletableFuture<Void> acquired;
		try (CacheLock lock = CacheLock.acquire(entry)) {
			acquired = acquireAsync(entry);
			assertThrows(TimeoutException.class, () -> acquired.get(500, MILLISECONDS));
		}
		acquired.get(30, SECONDS);
	}

	@Test
	void testOtherProcessWaits() throws Exception {
		Path entry = tempDir.resolve("entry");
		Path java = Paths.get(System.getProperty("java.home"), "bin", "java");
		Process holder = new ProcessBuilder(java.toString(), "-cp", System.getProperty("java.class.path"),
				HoldLock.class.getName(), entry.toString())
			.redirectError(ProcessBuilder.Redirect.INHERIT)
			.start();
		try {
			BufferedReader out = new BufferedReader(new InputStreamReader(holder.getInputStream(), UTF_8));
			assertThat(out.readLine(), equalTo("locked"));

			CompletableFuture<Void> acquired = acquireAsync(entry);
			assertThrows(TimeoutException.class, () -> acquired.get(500, MILLISECONDS));

			// the other process releases the lock when its input ends
			holder.getOutputStream().close();
			acquired.get(30, SECONDS);
		} finally {
			holder.destroyForcibly();
			// on Windows, the temp folder can't be removed while the process has the
			// lock file open
			holder.waitFor(30, SECONDS);
		}
	}

	/**
	 * A folder and a link to it are the same lock: the second waits, and does not
	 * fail with an OverlappingFileLockException.
	 */
	@Test
	void testLinkToTheFolderIsTheSameLock() throws Exception {
		Path out = Files.createDirectories(tempDir.resolve("target").resolve("out"));
		Path link = linkOrSkip(tempDir.resolve("link"), out);
		CompletableFuture<Void> viaLink;
		try (CacheLock lock = CacheLock.acquire(out.resolve("entry"))) {
			assertThat(CacheLock.lockFile(link.resolve("entry")), equalTo(CacheLock.lockFile(out.resolve("entry"))));
			viaLink = acquireAsync(link.resolve("entry"));
			assertThrows(TimeoutException.class, () -> viaLink.get(300, MILLISECONDS));
		}
		viaLink.get(30, SECONDS);
	}

	/**
	 * The same for a path with ".." after a link, where the file system follows the
	 * link first, so that alias/.. is target, not tempDir. Windows drops "alias\.."
	 * from the path before it looks at the link: there the path is another folder,
	 * with its own lock.
	 */
	@Test
	void testDotDotAfterALinkIsTheSameLock() throws Exception {
		Path out = Files.createDirectories(tempDir.resolve("target").resolve("out"));
		Path sub = Files.createDirectories(tempDir.resolve("target").resolve("sub"));
		Path alias = linkOrSkip(tempDir.resolve("alias"), sub);
		Path viaAlias = alias.resolve("..").resolve("out");
		Path marker = Files.createFile(out.resolve("marker"));
		assumeTrue(Files.exists(viaAlias.resolve("marker")) && Files.isSameFile(marker, viaAlias.resolve("marker")),
				"alias/.. is not the folder the link points into on this file system");
		CompletableFuture<Void> acquired;
		try (CacheLock lock = CacheLock.acquire(out.resolve("entry"))) {
			assertThat(CacheLock.lockFile(viaAlias.resolve("entry")),
					equalTo(CacheLock.lockFile(out.resolve("entry"))));
			acquired = acquireAsync(viaAlias.resolve("entry"));
			assertThrows(TimeoutException.class, () -> acquired.get(300, MILLISECONDS));
		}
		acquired.get(30, SECONDS);
	}

	/**
	 * A read-only cache (as in a container image) can't have a lock file, but
	 * running a script from it must still work.
	 */
	@Test
	void testReadOnlyCacheStillWorks() throws Exception {
		Path jars = Files.createDirectory(tempDir.resolve("jars"));
		Path entry = jars.resolve("app.java.1234");
		boolean readOnly = jars.toFile().setWritable(false) && !Files.isWritable(jars);
		try {
			// not, for example, when the tests run as root, or on Windows
			assumeTrue(readOnly, "the folder can't be made read-only here");
			CompletableFuture<Void> other;
			try (CacheLock lock = CacheLock.acquire(entry)) {
				assertThat(Files.exists(CacheLock.lockFile(entry)), is(false));
				// other threads of this process still wait
				other = acquireAsync(entry);
				assertThrows(TimeoutException.class, () -> other.get(300, MILLISECONDS));
			}
			other.get(30, SECONDS);
		} finally {
			jars.toFile().setWritable(true);
		}
	}

	private static Path linkOrSkip(Path link, Path target) {
		try {
			return Files.createSymbolicLink(link, target);
		} catch (IOException | UnsupportedOperationException e) {
			// for example, on Windows without the right to make links
			return abort("can't make a symbolic link here: " + e);
		}
	}

	private static CompletableFuture<Void> acquireAsync(Path entry) {
		CompletableFuture<Void> result = new CompletableFuture<>();
		Thread t = new Thread(() -> {
			try {
				try (CacheLock lock = CacheLock.acquire(entry)) {
					// acquired
				}
				// only after close(), so a test that waits for this has no lock file open
				result.complete(null);
			} catch (IOException e) {
				result.completeExceptionally(new UncheckedIOException(e));
			} catch (RuntimeException | Error e) {
				result.completeExceptionally(e);
			}
		});
		t.setDaemon(true);
		t.start();
		return result;
	}

	/**
	 * Run in another JVM: takes the lock, prints "locked", and holds the lock until
	 * its input ends.
	 */
	public static class HoldLock {
		public static void main(String[] args) throws IOException {
			try (CacheLock lock = CacheLock.acquire(Paths.get(args[0]))) {
				System.out.println("locked");
				System.out.flush();
				while (System.in.read() != -1) {
					// wait
				}
			}
		}
	}
}
