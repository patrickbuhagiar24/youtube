package com.patrickbuhagiar.youtv;

import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.BaseDataSource;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;

import java.io.IOException;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Exposes sequential SABR media segments as a byte stream for Media3 progressive extractors. */
@UnstableApi
final class YouTubeSabrDataSource extends BaseDataSource {
    private final YouTubeSabrSession session;
    private final YouTubeStreamResolver.Format format;

    private DataSpec dataSpec;
    private byte[] segmentBytes;
    private int segmentOffset;
    private long requestedPosition;
    private long filePosition;
    private long nextPlayerTimeMs;
    private long bytesRemaining;
    private boolean opened;

    YouTubeSabrDataSource(YouTubeSabrSession session, YouTubeStreamResolver.Format format) {
        super(true);
        this.session = session;
        this.format = format;
    }

    @Override
    public long open(DataSpec dataSpec) throws IOException {
        this.dataSpec = dataSpec;
        this.requestedPosition = Math.max(0L, dataSpec.position);
        this.filePosition = requestedPosition;
        this.nextPlayerTimeMs = session.estimateTimeForByte(format, requestedPosition);
        this.bytesRemaining = dataSpec.length == C.LENGTH_UNSET ? Long.MAX_VALUE : dataSpec.length;
        this.segmentBytes = null;
        this.segmentOffset = 0;
        transferInitializing(dataSpec);
        transferStarted(dataSpec);
        opened = true;
        return dataSpec.length == C.LENGTH_UNSET ? C.LENGTH_UNSET : dataSpec.length;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        if (length == 0) return 0;
        if (!opened) throw new IOException("The SABR data source is not open.");
        if (bytesRemaining == 0) return C.RESULT_END_OF_INPUT;

        while (segmentBytes == null || segmentOffset >= segmentBytes.length) {
            YouTubeSabrSession.SabrSegment segment = session.nextSegment(format, nextPlayerTimeMs);
            if (segment == null) return C.RESULT_END_OF_INPUT;

            if (segment.initialization) {
                if (requestedPosition > 0) {
                    filePosition = Math.max(filePosition, segment.bytes.length);
                    continue;
                }
            } else {
                long segmentStart = segment.byteStart >= 0 ? segment.byteStart : filePosition;
                long segmentEnd = segmentStart + segment.bytes.length;
                filePosition = Math.max(filePosition, segmentEnd);
                if (segment.durationMs > 0) {
                    nextPlayerTimeMs = Math.max(nextPlayerTimeMs,
                            segment.startTimeMs + segment.durationMs);
                } else {
                    nextPlayerTimeMs = Math.max(nextPlayerTimeMs, segment.startTimeMs + 1L);
                }
                if (segmentEnd <= requestedPosition) continue;
                segmentOffset = (int) Math.max(0L, requestedPosition - segmentStart);
            }

            if (segment.initialization) {
                segmentOffset = 0;
                filePosition = Math.max(filePosition, segment.byteStart >= 0
                        ? segment.byteStart + segment.bytes.length : segment.bytes.length);
            }
            segmentBytes = segment.bytes;
        }

        int available = segmentBytes.length - segmentOffset;
        int bytesToCopy = (int) Math.min(Math.min((long) length, available), bytesRemaining);
        System.arraycopy(segmentBytes, segmentOffset, buffer, offset, bytesToCopy);
        segmentOffset += bytesToCopy;
        requestedPosition += bytesToCopy;
        if (bytesRemaining != Long.MAX_VALUE) bytesRemaining -= bytesToCopy;
        bytesTransferred(bytesToCopy);
        return bytesToCopy;
    }

    @Override
    public Uri getUri() {
        return dataSpec == null ? null : dataSpec.uri;
    }

    @Override
    public Map<String, List<String>> getResponseHeaders() {
        return Collections.emptyMap();
    }

    @Override
    public void close() {
        if (opened) {
            opened = false;
            transferEnded();
        }
        dataSpec = null;
        segmentBytes = null;
        segmentOffset = 0;
        bytesRemaining = 0L;
    }

    static final class Factory implements DataSource.Factory {
        private final YouTubeSabrSession session;
        private final YouTubeStreamResolver.Format format;

        Factory(YouTubeSabrSession session, YouTubeStreamResolver.Format format) {
            this.session = session;
            this.format = format;
        }

        @Override
        public DataSource createDataSource() {
            return new YouTubeSabrDataSource(session, format);
        }
    }
}
