package dev.afterfall;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.ReadableByteChannel;
import java.nio.channels.SeekableByteChannel;
import java.nio.channels.WritableByteChannel;
import java.nio.file.AccessMode;
import java.nio.file.CopyOption;
import java.nio.file.DirectoryStream;
import java.nio.file.FileStore;
import java.nio.file.FileSystem;
import java.nio.file.LinkOption;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.WatchService;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.FileAttributeView;
import java.nio.file.attribute.UserPrincipalLookupService;
import java.nio.file.spi.FileSystemProvider;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * A real file whose channel fails on request, so that the tested class needs no hook. Each fault happens once. Only
 * opening a {@link FileChannel} is supported.
 */
final class FaultyFile {
    /** WRITE stops halfway. FORCE and CLOSE fail after the real work, which is the worst case. */
    enum Fault { WRITE, FORCE, TRUNCATE, CLOSE }

    final Set<Fault> faults = EnumSet.noneOf(Fault.class);
    final Path path;

    FaultyFile(Path real) {
        var system = new Files(new Provider(real));
        path = (Path) Proxy.newProxyInstance(FaultyFile.class.getClassLoader(), new Class<?>[] {Path.class},
                (proxy, method, args) -> method.getName().equals("getFileSystem") ? system : method.invoke(real, args));
    }

    private void check(Fault fault) throws IOException {
        if (faults.remove(fault)) throw new IOException("injected " + fault);
    }

    private static UnsupportedOperationException unused() {
        return new UnsupportedOperationException("not needed by this test");
    }

    private final class Channel extends FileChannel {
        private final FileChannel real;

        Channel(FileChannel real) {
            this.real = real;
        }

        @Override public int write(ByteBuffer data) throws IOException {
            if (faults.contains(Fault.WRITE)) real.write(data.slice(data.position(), data.remaining() / 2));
            check(Fault.WRITE);
            return real.write(data);
        }

        @Override public void force(boolean metadata) throws IOException {
            real.force(metadata);
            check(Fault.FORCE);
        }

        @Override public FileChannel truncate(long size) throws IOException {
            check(Fault.TRUNCATE);
            real.truncate(size);
            return this;
        }

        @Override protected void implCloseChannel() throws IOException {
            real.close();
            check(Fault.CLOSE);
        }

        @Override public long size() throws IOException { return real.size(); }
        @Override public long position() throws IOException { return real.position(); }
        @Override public FileChannel position(long position) throws IOException {
            real.position(position);
            return this;
        }

        @Override public int read(ByteBuffer data) { throw unused(); }
        @Override public int read(ByteBuffer data, long position) { throw unused(); }
        @Override public long read(ByteBuffer[] data, int offset, int length) { throw unused(); }
        @Override public int write(ByteBuffer data, long position) { throw unused(); }
        @Override public long write(ByteBuffer[] data, int offset, int length) { throw unused(); }
        @Override public long transferTo(long position, long count, WritableByteChannel target) { throw unused(); }
        @Override public long transferFrom(ReadableByteChannel source, long position, long count) { throw unused(); }
        @Override public MappedByteBuffer map(MapMode mode, long position, long size) { throw unused(); }
        @Override public FileLock lock(long position, long size, boolean shared) { throw unused(); }
        @Override public FileLock tryLock(long position, long size, boolean shared) { throw unused(); }
    }

    private final class Provider extends FileSystemProvider {
        private final Path real;

        Provider(Path real) {
            this.real = real;
        }

        @Override public FileChannel newFileChannel(Path path, Set<? extends OpenOption> options,
                FileAttribute<?>... attributes) throws IOException {
            return new Channel(FileChannel.open(real, options, attributes));
        }

        @Override public String getScheme() { return "faulty"; }
        @Override public FileSystem newFileSystem(URI uri, Map<String, ?> env) { throw unused(); }
        @Override public FileSystem getFileSystem(URI uri) { throw unused(); }
        @Override public Path getPath(URI uri) { throw unused(); }
        @Override public SeekableByteChannel newByteChannel(Path path, Set<? extends OpenOption> options,
                FileAttribute<?>... attributes) { throw unused(); }
        @Override public DirectoryStream<Path> newDirectoryStream(Path dir, DirectoryStream.Filter<? super Path> filter) {
            throw unused();
        }
        @Override public void createDirectory(Path dir, FileAttribute<?>... attributes) { throw unused(); }
        @Override public void delete(Path path) { throw unused(); }
        @Override public void copy(Path source, Path target, CopyOption... options) { throw unused(); }
        @Override public void move(Path source, Path target, CopyOption... options) { throw unused(); }
        @Override public boolean isSameFile(Path path, Path other) { throw unused(); }
        @Override public boolean isHidden(Path path) { throw unused(); }
        @Override public FileStore getFileStore(Path path) { throw unused(); }
        @Override public void checkAccess(Path path, AccessMode... modes) { throw unused(); }
        @Override public <V extends FileAttributeView> V getFileAttributeView(Path path, Class<V> type,
                LinkOption... options) { throw unused(); }
        @Override public <A extends BasicFileAttributes> A readAttributes(Path path, Class<A> type,
                LinkOption... options) { throw unused(); }
        @Override public Map<String, Object> readAttributes(Path path, String names, LinkOption... options) {
            throw unused();
        }
        @Override public void setAttribute(Path path, String name, Object value, LinkOption... options) { throw unused(); }
    }

    /** Only leads {@link FileChannel#open} to the provider. */
    private static final class Files extends FileSystem {
        private final FileSystemProvider provider;

        Files(FileSystemProvider provider) {
            this.provider = provider;
        }

        @Override public FileSystemProvider provider() { return provider; }
        @Override public void close() { throw unused(); }
        @Override public boolean isOpen() { return true; }
        @Override public boolean isReadOnly() { return false; }
        @Override public String getSeparator() { throw unused(); }
        @Override public Iterable<Path> getRootDirectories() { throw unused(); }
        @Override public Iterable<FileStore> getFileStores() { throw unused(); }
        @Override public Set<String> supportedFileAttributeViews() { throw unused(); }
        @Override public Path getPath(String first, String... more) { throw unused(); }
        @Override public PathMatcher getPathMatcher(String pattern) { throw unused(); }
        @Override public UserPrincipalLookupService getUserPrincipalLookupService() { throw unused(); }
        @Override public WatchService newWatchService() { throw unused(); }
    }
}
