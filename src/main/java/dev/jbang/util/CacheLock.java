package dev.jbang.util;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.FileLockInterruptionException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * An exclusive lock on a cache entry, shared by all threads and all JBang
 * processes. It is held on a separate {@code <entry>.lock} file, which is never
 * deleted, so every process always locks the same file.
 */
public final class CacheLock implements AutoCloseable {
	// A JVM can't hold two FileLocks on the same file, so threads of one process
	// first serialize on an in-memory lock.
	private static final ConcurrentHashMap<Path, ReentrantLock> localLocks = new ConcurrentHashMap<>();

	private final ReentrantLock localLock;
	private final FileChannel channel;
	private final FileLock fileLock;

	private CacheLock(ReentrantLock localLock, FileChannel channel, FileLock fileLock) {
		this.localLock = localLock;
		this.channel = channel;
		this.fileLock = fileLock;
	}

	/**
	 * Waits until no other thread or process holds the lock for {@code entry} and
	 * then takes it. A thread that already holds the lock gets it again.
	 * <p>
	 * When the lock file can't be created or locked (a read-only cache, or a file
	 * system without file locks), only other threads of this process wait, as other
	 * processes can't be kept out.
	 */
	public static CacheLock acquire(Path entry) throws IOException {
		Path lockFile = lockFile(entry);
		ReentrantLock localLock = localLocks.computeIfAbsent(lockFile, p -> new ReentrantLock());
		localLock.lock();
		if (localLock.getHoldCount() > 1) {
			// the file lock is already held by an outer acquire() of this thread
			return new CacheLock(localLock, null, null);
		}
		FileChannel channel = null;
		try {
			Files.createDirectories(lockFile.getParent());
			channel = FileChannel.open(lockFile, StandardOpenOption.CREATE, StandardOpenOption.WRITE);
			FileLock fileLock = channel.tryLock();
			if (fileLock == null) {
				Util.verboseMsg("Waiting for another JBang process to finish with " + entry);
				fileLock = channel.lock();
			}
			return new CacheLock(localLock, channel, fileLock);
		} catch (FileLockInterruptionException e) {
			closeAfterError(channel, e);
			localLock.unlock();
			throw e;
		} catch (IOException | UnsupportedOperationException e) {
			closeAfterError(channel, e);
			Util.verboseMsg("Can't lock " + lockFile + ", going on without it: " + e);
			return new CacheLock(localLock, null, null);
		} catch (RuntimeException | Error e) {
			closeAfterError(channel, e);
			localLock.unlock();
			throw e;
		}
	}

	private static void closeAfterError(FileChannel channel, Throwable error) {
		if (channel != null) {
			try {
				channel.close();
			} catch (IOException ex) {
				error.addSuppressed(ex);
			}
		}
	}

	/**
	 * The lock file for {@code entry}, in the real folder of the entry, so that a
	 * folder and a link to it (or a path with {@code ..} after a link) give the
	 * same lock file, and the same lock in this process.
	 */
	static Path lockFile(Path entry) {
		Path abs = entry.toAbsolutePath();
		Path folder = abs.getParent();
		try {
			// createDirectories() fails for a link to a folder
			if (!Files.isDirectory(folder)) {
				Files.createDirectories(folder);
			}
			folder = folder.toRealPath();
		} catch (IOException e) {
			// a read-only cache: acquire() goes on without the file lock
			folder = folder.normalize();
		}
		return folder.resolve(abs.getFileName() + ".lock");
	}

	@Override
	public void close() throws IOException {
		try {
			if (fileLock != null) {
				try {
					fileLock.release();
				} finally {
					channel.close();
				}
			}
		} finally {
			localLock.unlock();
		}
	}
}
