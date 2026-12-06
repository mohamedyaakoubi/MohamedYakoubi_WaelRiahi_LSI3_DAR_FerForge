package tn.fss.ferforge.server.core;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import tn.fss.ferforge.common.record.RecordChain;

/**
 * The append-only, hash-chained record (design section 4, F10). One JSON line per record, chained
 * by the rule in {@link RecordChain}, which the audit tool and the restore share. A record is
 * flushed to disk before {@link #append} returns, and the whole chain is checked when the file is
 * opened (threat model T4, T43).
 */
public final class Journal implements AutoCloseable {

    public static final String GENESIS = RecordChain.GENESIS;

    public record Entry(long position, String type, Map<String, Object> payload, long serverMillis,
                        String prevHash, String hash) {}

    private final FileChannel channel;
    private final List<Entry> entries;
    /**
     * Set when a write fails. The file may then hold part of a record that memory does not, so every
     * later write is refused instead of extending a chain that would no longer verify.
     */
    private boolean broken;

    private Journal(FileChannel channel, List<Entry> entries) {
        this.channel = channel;
        this.entries = entries;
    }

    public static Journal open(Path file) throws IOException {
        List<Entry> entries = new ArrayList<>();
        if (Files.exists(file)) {
            for (RecordChain.Link link : RecordChain.verify(Files.readAllLines(file, StandardCharsets.UTF_8))) {
                entries.add(new Entry(link.position(), link.type(), link.payload(), link.serverMillis(), link.prevHash(), link.hash()));
            }
        }
        FileChannel channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.APPEND);
        return new Journal(channel, entries);
    }

    public synchronized Entry append(String type, Map<String, Object> payload, long serverMillis) {
        if (broken) {
            throw new IllegalStateException("an earlier write to the record failed; restart the server");
        }
        long position = entries.size();
        String prev = entries.isEmpty() ? GENESIS : entries.get(entries.size() - 1).hash();
        RecordChain.Link link = RecordChain.link(position, type, payload, serverMillis, prev);
        try {
            channel.write(ByteBuffer.wrap((RecordChain.line(link) + "\n").getBytes(StandardCharsets.UTF_8)));
            channel.force(true);
        } catch (IOException e) {
            broken = true;
            throw new IllegalStateException("could not write the record to disk", e);
        }
        Entry entry = new Entry(position, type, link.payload(), serverMillis, prev, link.hash());
        entries.add(entry);
        return entry;
    }

    public synchronized int size() {
        return entries.size();
    }

    public synchronized String headHash() {
        return entries.isEmpty() ? GENESIS : entries.get(entries.size() - 1).hash();
    }

    public synchronized List<Entry> entries() {
        return List.copyOf(entries);
    }

    /** The records from {@code position} on, at most {@code most} (for the off-site copy). */
    public synchronized List<Entry> from(long position, int most) {
        int start = (int) Math.min(Math.max(position, 0), entries.size());
        int end = (int) Math.min(entries.size(), (long) start + Math.max(most, 0)); // long: start + most may pass Integer.MAX_VALUE
        return List.copyOf(entries.subList(start, end));
    }

    /** The exact line of a record, as written to the file. */
    public static String line(Entry entry) {
        return RecordChain.line(new RecordChain.Link(entry.position(), entry.type(), entry.payload(), entry.serverMillis(),
                entry.prevHash(), entry.hash()));
    }

    @Override
    public synchronized void close() throws IOException {
        channel.close();
    }
}
