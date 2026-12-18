package com.patrickbuhagiar.youtv;

import android.net.Uri;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * A small VOD SABR/UMP session used as a byte-addressable source by Media3's progressive
 * extractors. It requests both selected tracks, keeps the received media parts, and exposes the
 * initialized media segments to the audio/video DataSources.
 */
final class YouTubeSabrSession {
    private static final int UMP_MEDIA_HEADER = 20;
    private static final int UMP_MEDIA = 21;
    private static final int UMP_MEDIA_END = 22;
    private static final int UMP_NEXT_REQUEST_POLICY = 35;
    private static final int UMP_FORMAT_INITIALIZATION_METADATA = 42;
    private static final int UMP_SABR_REDIRECT = 43;
    private static final int UMP_SABR_ERROR = 44;
    private static final int UMP_RELOAD_PLAYER_RESPONSE = 46;
    private static final int UMP_SABR_CONTEXT_UPDATE = 57;
    private static final int UMP_STREAM_PROTECTION_STATUS = 58;
    private static final int UMP_SABR_CONTEXT_SENDING_POLICY = 59;
    private static final int MAX_UMP_PART_BYTES = 32 * 1024 * 1024 + 1;
    private static final int MAX_MEDIA_SEGMENT_BYTES = 32 * 1024 * 1024;
    private static final long MAX_QUEUED_MEDIA_BYTES = 64L * 1024L * 1024L;
    private static final int MAX_EMPTY_RESPONSES = 4;

    private final YouTubeStreamResolver.ResolvedStream stream;
    private final YouTubeStreamResolver.Format videoFormat;
    private final YouTubeStreamResolver.Format audioFormat;
    private final byte[] ustreamerConfig;
    private final Map<Integer, Deque<SabrSegment>> pendingByItag = new HashMap<>();
    private final Map<Integer, PendingSegment> pendingMediaByHeaderId = new HashMap<>();
    private final Set<String> receivedKeys = new LinkedHashSet<>();
    private final Set<Integer> initializedItags = new HashSet<>();
    private final Map<Integer, SabrContext> contexts = new HashMap<>();
    private final Set<Integer> activeContextTypes = new HashSet<>();

    private String streamingUrl;
    private byte[] playbackCookie;
    private long requestNumber;
    private long responseBackoffMs;
    private long responseDurationMs;
    private long queuedMediaBytes;
    private boolean protectionTokenRejected;

    YouTubeSabrSession(YouTubeStreamResolver.ResolvedStream stream,
                       YouTubeStreamResolver.Format videoFormat,
                       YouTubeStreamResolver.Format audioFormat) throws IOException {
        if (stream == null || videoFormat == null || audioFormat == null
                || stream.serverAbrStreamingUrl.isEmpty()
                || stream.videoPlaybackUstreamerConfig.isEmpty()) {
            throw new IOException("YouTube did not provide the SABR URL, configuration, and audio/video formats.");
        }
        this.stream = stream;
        this.videoFormat = videoFormat;
        this.audioFormat = audioFormat;
        this.streamingUrl = stream.serverAbrStreamingUrl;
        this.responseDurationMs = stream.durationMs;
        byte[] decodedConfig;
        String encodedConfig = stream.videoPlaybackUstreamerConfig.trim();
        try {
            decodedConfig = Base64.decode(encodedConfig, Base64.URL_SAFE | Base64.NO_WRAP);
        } catch (IllegalArgumentException urlSafeFailure) {
            try {
                decodedConfig = Base64.decode(encodedConfig, Base64.DEFAULT | Base64.NO_WRAP);
            } catch (IllegalArgumentException standardFailure) {
                standardFailure.addSuppressed(urlSafeFailure);
                throw new IOException("YouTube returned an invalid SABR configuration.", standardFailure);
            }
        }
        this.ustreamerConfig = decodedConfig;
        if (ustreamerConfig.length == 0) {
            throw new IOException("YouTube returned an empty SABR configuration.");
        }
    }

    synchronized SabrSegment nextSegment(YouTubeStreamResolver.Format format, long playerTimeMs)
            throws IOException {
        if (format == null || format.itag < 0) throw new IOException("The SABR track has no format ID.");
        Deque<SabrSegment> queue = queueFor(format.itag);
        SabrSegment available = takeQueuedSegment(queue, playerTimeMs);
        if (available != null) return available;
        if (isAtEnd(playerTimeMs)) return null;

        int emptyResponses = 0;
        while (emptyResponses < MAX_EMPTY_RESPONSES) {
            waitForServerBackoff();
            fetch(playerTimeMs);
            available = takeQueuedSegment(queue, playerTimeMs);
            if (available != null) return available;
            if (isAtEnd(playerTimeMs)) return null;
            emptyResponses++;
        }

        String suffix = protectionTokenRejected
                ? " YouTube rejected or requires a proof-of-origin token; Youtv cannot currently mint one."
                : " YouTube sent no media bytes for the selected formats.";
        throw new IOException("The SABR stream could not provide the next media segment." + suffix);
    }

    synchronized long estimateTimeForByte(YouTubeStreamResolver.Format format, long bytePosition) {
        if (bytePosition <= 0) return 0L;
        long durationMs = responseDurationMs > 0 ? responseDurationMs : stream.durationMs;
        if (durationMs > 0 && format.contentLength > 0) {
            return Math.max(0L, Math.min(durationMs - 1,
                    (long) ((double) bytePosition * durationMs / format.contentLength)));
        }
        if (format.bitrate > 0) {
            return Math.max(0L, bytePosition * 8_000L / format.bitrate);
        }
        return 0L;
    }

    private Deque<SabrSegment> queueFor(int itag) {
        Deque<SabrSegment> queue = pendingByItag.get(itag);
        if (queue == null) {
            queue = new ArrayDeque<>();
            pendingByItag.put(itag, queue);
        }
        return queue;
    }

    private SabrSegment takeQueuedSegment(Deque<SabrSegment> queue, long playerTimeMs) {
        while (!queue.isEmpty()) {
            SabrSegment segment = queue.peekFirst();
            if (segment.initialization) {
                removeQueuedSegment(queue);
                if (playerTimeMs > 0) continue;
                return segment;
            }
            if (segment.startTimeMs + Math.max(1L, segment.durationMs) < playerTimeMs - 500L) {
                removeQueuedSegment(queue);
                continue;
            }
            removeQueuedSegment(queue);
            return segment;
        }
        return null;
    }

    private void removeQueuedSegment(Deque<SabrSegment> queue) {
        SabrSegment removed = queue.removeFirst();
        queuedMediaBytes = Math.max(0L, queuedMediaBytes - removed.bytes.length);
        receivedKeys.remove(removed.dedupeKey);
    }

    private boolean isAtEnd(long playerTimeMs) {
        long duration = responseDurationMs > 0 ? responseDurationMs : stream.durationMs;
        return duration > 0 && playerTimeMs >= duration;
    }

    private void waitForServerBackoff() throws IOException {
        long delay = Math.min(responseBackoffMs, 15_000L);
        responseBackoffMs = 0L;
        if (delay <= 0) return;
        try {
            Thread.sleep(delay);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("Playback was interrupted while waiting for YouTube's SABR server.", exception);
        }
    }

    private void fetch(long playerTimeMs) throws IOException {
        HttpURLConnection connection = null;
        try {
            byte[] body = buildAbrRequest(playerTimeMs);
            Uri requestUri = withRequestNumber(requestNumber++);
            connection = (HttpURLConnection) new URL(requestUri.toString()).openConnection();
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(35_000);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/x-protobuf");
            connection.setRequestProperty("Accept", "application/vnd.yt-ump");
            connection.setRequestProperty("Accept-Encoding", "identity");
            connection.setRequestProperty("Origin", "https://www.youtube.com");
            connection.setRequestProperty("Referer", "https://www.youtube.com/");
            connection.setRequestProperty("User-Agent", stream.profile.userAgent());
            connection.setRequestProperty("X-YouTube-Client-Name", Integer.toString(stream.profile.clientId));
            connection.setRequestProperty("X-YouTube-Client-Version", stream.profile.version);
            if (!stream.visitorData.isEmpty()) {
                connection.setRequestProperty("X-Goog-Visitor-Id", stream.visitorData);
            }
            connection.setFixedLengthStreamingMode(body.length);
            try (java.io.OutputStream output = connection.getOutputStream()) {
                output.write(body);
            }

            int status = connection.getResponseCode();
            InputStream input = status >= 200 && status < 300
                    ? connection.getInputStream() : connection.getErrorStream();
            if (status < 200 || status >= 300) {
                String detail = input == null ? "" : new String(readLimited(input, 4096), java.nio.charset.StandardCharsets.UTF_8);
                throw new IOException("YouTube SABR returned HTTP " + status
                        + (detail.isEmpty() ? "." : ": " + detail));
            }
            String contentType = connection.getContentType();
            if (contentType != null && !contentType.toLowerCase(java.util.Locale.ROOT)
                    .contains("vnd.yt-ump")) {
                String detail = input == null ? "" : new String(readLimited(input, 4096), java.nio.charset.StandardCharsets.UTF_8);
                throw new IOException("YouTube returned an unexpected SABR content type: " + contentType
                        + (detail.isEmpty() ? "" : " (" + detail + ")"));
            }
            if (input == null) throw new IOException("YouTube returned an empty SABR response.");
            try (InputStream response = input) {
                readUmpResponse(response);
            }
        } catch (IOException exception) {
            throw exception;
        } catch (Exception exception) {
            throw new IOException("Could not read YouTube's SABR stream.", exception);
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private Uri withRequestNumber(long number) {
        Uri current = Uri.parse(streamingUrl);
        Uri.Builder builder = current.buildUpon().clearQuery();
        for (String name : current.getQueryParameterNames()) {
            if ("rn".equals(name)) continue;
            for (String value : current.getQueryParameters(name)) {
                builder.appendQueryParameter(name, value);
            }
        }
        return builder.appendQueryParameter("rn", Long.toString(number)).build();
    }

    private byte[] buildAbrRequest(long playerTimeMs) {
        ProtoWriter abrState = new ProtoWriter();
        abrState.uint64(23, 1_000_000L); // bandwidth estimate, bytes per second
        abrState.int32(21, videoFormat.height);
        abrState.uint64(28, Math.max(0L, playerTimeMs));
        abrState.int32(34, 2); // fullscreen visibility
        abrState.float32(35, 1f);
        abrState.int32(40, 3); // video and audio enabled
        if (!audioFormat.audioTrackId.isEmpty()) abrState.string(69, audioFormat.audioTrackId);
        byte[] mediaCapabilities = buildMediaCapabilities();
        if (mediaCapabilities.length > 0) abrState.message(38, mediaCapabilities);

        ProtoWriter clientInfo = new ProtoWriter();
        clientInfo.string(1, "en");
        clientInfo.string(12, stream.profile.deviceMake);
        clientInfo.string(13, stream.profile.deviceModel);
        clientInfo.int32(16, stream.profile.clientId);
        clientInfo.string(17, stream.profile.version);
        clientInfo.string(18, stream.profile.osName);
        clientInfo.string(19, stream.profile.osVersion);

        ProtoWriter streamerContext = new ProtoWriter();
        streamerContext.message(1, clientInfo.toByteArray());
        if (playbackCookie != null && playbackCookie.length > 0) {
            streamerContext.bytes(3, playbackCookie);
        }
        for (Integer type : activeContextTypes) {
            SabrContext context = contexts.get(type);
            if (context == null) continue;
            ProtoWriter encoded = new ProtoWriter();
            encoded.int32(1, context.type);
            encoded.bytes(2, context.value);
            streamerContext.message(5, encoded.toByteArray());
        }
        for (Map.Entry<Integer, SabrContext> entry : contexts.entrySet()) {
            if (!activeContextTypes.contains(entry.getKey())) {
                streamerContext.int32(6, entry.getKey());
            }
        }

        ProtoWriter abrRequest = new ProtoWriter();
        abrRequest.message(1, abrState.toByteArray());
        for (Integer itag : initializedItags) {
            YouTubeStreamResolver.Format format = formatFor(itag);
            if (format != null) abrRequest.message(2, format.formatIdProto());
        }
        abrRequest.bytes(5, ustreamerConfig);
        abrRequest.message(16, audioFormat.formatIdProto());
        abrRequest.message(17, videoFormat.formatIdProto());
        abrRequest.message(19, streamerContext.toByteArray());
        return abrRequest.toByteArray();
    }

    private byte[] buildMediaCapabilities() {
        ProtoWriter capabilities = new ProtoWriter();
        String videoCodec = videoFormat.mimeType.toLowerCase(java.util.Locale.ROOT);
        int videoCodecId = videoCodec.contains("av01") ? 8
                : videoCodec.contains("vp9") ? 4
                : videoCodec.contains("avc") ? 2 : 2;
        ProtoWriter video = new ProtoWriter();
        video.int32(1, videoCodecId);
        video.bool(2, true);
        if (videoFormat.height > 0) video.int32(3, videoFormat.height);
        if (videoFormat.width > 0) video.int32(4, videoFormat.width);
        if (videoFormat.fps > 0) video.int32(11, videoFormat.fps);
        if (videoFormat.bitrate > 0) video.int32(12, videoFormat.bitrate);
        capabilities.message(1, video.toByteArray());

        String audioCodec = audioFormat.mimeType.toLowerCase(java.util.Locale.ROOT);
        int audioCodecId = audioCodec.contains("opus") ? 3
                : audioCodec.contains("eac3") ? 5
                : audioCodec.contains("ac3") ? 7 : 1;
        ProtoWriter audio = new ProtoWriter();
        audio.int32(1, audioCodecId);
        audio.int32(2, 2);
        if (audioFormat.bitrate > 0) audio.int32(3, audioFormat.bitrate);
        capabilities.message(2, audio.toByteArray());
        capabilities.int32(5, 3);
        return capabilities.toByteArray();
    }

    private YouTubeStreamResolver.Format formatFor(int itag) {
        if (videoFormat.itag == itag) return videoFormat;
        if (audioFormat.itag == itag) return audioFormat;
        return null;
    }

    private void readUmpResponse(InputStream input) throws IOException {
        pendingMediaByHeaderId.clear();
        while (true) {
            long partType = readUmpVarint(input);
            if (partType < 0) break;
            long partLength = readUmpVarint(input);
            if (partLength < 0 || partLength > MAX_UMP_PART_BYTES) {
                throw new IOException("YouTube returned an invalid SABR UMP part length.");
            }
            byte[] payload = readExactly(input, (int) partLength);
            switch ((int) partType) {
                case UMP_MEDIA_HEADER:
                    readMediaHeader(payload);
                    break;
                case UMP_MEDIA:
                    appendMediaData(payload);
                    break;
                case UMP_MEDIA_END:
                    finishMedia(payload);
                    break;
                case UMP_NEXT_REQUEST_POLICY:
                    readNextRequestPolicy(payload);
                    break;
                case UMP_FORMAT_INITIALIZATION_METADATA:
                    readFormatInitializationMetadata(payload);
                    break;
                case UMP_SABR_REDIRECT:
                    readRedirect(payload);
                    break;
                case UMP_SABR_ERROR:
                    throw readSabrError(payload);
                case UMP_RELOAD_PLAYER_RESPONSE:
                    throw new IOException("YouTube requested a refreshed player response for this SABR session. "
                            + "Retry playback to resolve a fresh stream.");
                case UMP_SABR_CONTEXT_UPDATE:
                    readSabrContextUpdate(payload);
                    break;
                case UMP_STREAM_PROTECTION_STATUS:
                    readStreamProtectionStatus(payload);
                    break;
                case UMP_SABR_CONTEXT_SENDING_POLICY:
                    readSabrContextPolicy(payload);
                    break;
                default:
                    // UMP permits additional control parts. Media parts remain usable when an
                    // unknown control part is ignored, so only framing and selected media matter.
                    break;
            }
        }
        if (!pendingMediaByHeaderId.isEmpty()) {
            pendingMediaByHeaderId.clear();
        }
    }

    private void readMediaHeader(byte[] payload) throws IOException {
        ProtoReader reader = new ProtoReader(payload);
        int headerId = -1;
        int itag = -1;
        String videoId = "";
        boolean initialization = false;
        long segmentNumber = -1L;
        long startMs = 0L;
        long durationMs = 0L;
        long byteStart = -1L;
        long expectedLength = 0L;
        while (reader.hasRemaining()) {
            int tag = reader.readTag();
            int field = tag >>> 3;
            int wire = tag & 7;
            switch (field) {
                case 1: headerId = (int) reader.readVarint(); break;
                case 2: videoId = reader.readString(wire); break;
                case 3: itag = (int) reader.readVarint(); break;
                case 6: byteStart = reader.readVarint(); break;
                case 8: initialization = reader.readVarint() != 0; break;
                case 9: segmentNumber = reader.readVarint(); break;
                case 11: startMs = reader.readVarint(); break;
                case 12: durationMs = reader.readVarint(); break;
                case 13:
                    if (wire == 2) {
                        int nestedItag = parseFormatIdItag(reader.readBytes());
                        if (itag < 0) itag = nestedItag;
                    } else reader.skip(wire);
                    break;
                case 14: expectedLength = reader.readVarint(); break;
                default: reader.skip(wire); break;
            }
        }
        if (headerId < 0 || headerId > 255 || itag < 0 || formatFor(itag) == null
                || (!videoId.isEmpty() && !stream.videoId.equals(videoId))) return;
        if (expectedLength > MAX_MEDIA_SEGMENT_BYTES) {
            throw new IOException("YouTube announced an oversized SABR media segment.");
        }
        PendingSegment pending = new PendingSegment(itag, headerId, initialization, segmentNumber,
                startMs, durationMs, byteStart, expectedLength);
        pendingMediaByHeaderId.put(headerId, pending);
        if (initialization) initializedItags.add(itag);
    }

    private void appendMediaData(byte[] payload) throws IOException {
        if (payload.length < 1) return;
        int headerId = payload[0] & 0xff;
        PendingSegment segment = pendingMediaByHeaderId.get(headerId);
        if (segment == null) return;
        int incomingBytes = payload.length - 1;
        long bufferedBytes = (long) segment.bytes.size() + incomingBytes;
        if (bufferedBytes > MAX_MEDIA_SEGMENT_BYTES
                || (segment.expectedLength > 0 && bufferedBytes > segment.expectedLength)) {
            throw new IOException("YouTube returned an oversized or inconsistent SABR media segment.");
        }
        segment.bytes.write(payload, 1, incomingBytes);
    }

    private boolean finishMedia(byte[] payload) throws IOException {
        if (payload.length < 1) return false;
        int headerId = payload[0] & 0xff;
        PendingSegment pending = pendingMediaByHeaderId.remove(headerId);
        if (pending == null) return false;
        if (pending.expectedLength > 0 && pending.bytes.size() != pending.expectedLength) return false;
        byte[] bytes = pending.bytes.toByteArray();
        if (bytes.length == 0) return false;
        String key = pending.itag + ":" + (pending.initialization ? "init"
                : pending.segmentNumber >= 0 ? Long.toString(pending.segmentNumber)
                : Long.toString(pending.startMs));
        if (!receivedKeys.add(key)) return false;
        while (receivedKeys.size() > 2048) {
            Iterator<String> iterator = receivedKeys.iterator();
            if (iterator.hasNext()) {
                iterator.next();
                iterator.remove();
            }
        }
        if (queuedMediaBytes + bytes.length > MAX_QUEUED_MEDIA_BYTES) {
            receivedKeys.remove(key);
            throw new IOException("YouTube SABR sent too much media ahead of playback.");
        }
        SabrSegment segment = new SabrSegment(pending.itag, pending.initialization,
                pending.segmentNumber, pending.startMs, pending.durationMs,
                pending.byteStart, key, bytes);
        queueFor(pending.itag).addLast(segment);
        queuedMediaBytes += bytes.length;
        return true;
    }

    private void readNextRequestPolicy(byte[] payload) throws IOException {
        ProtoReader reader = new ProtoReader(payload);
        while (reader.hasRemaining()) {
            int tag = reader.readTag();
            int field = tag >>> 3;
            int wire = tag & 7;
            if (field == 4) responseBackoffMs = Math.max(0L, Math.min(30_000L, reader.readVarint()));
            else if (field == 7) playbackCookie = reader.readBytes();
            else if (field == 8) {
                String id = reader.readString(wire);
                if (!id.isEmpty() && !stream.videoId.equals(id)) {
                    throw new IOException("YouTube SABR returned a policy for a different video.");
                }
            } else reader.skip(wire);
        }
    }

    private void readFormatInitializationMetadata(byte[] payload) throws IOException {
        ProtoReader reader = new ProtoReader(payload);
        long endTimeMs = 0L;
        long endTimeTicks = 0L;
        long endTimeTimescale = 0L;
        String videoId = "";
        while (reader.hasRemaining()) {
            int tag = reader.readTag();
            int field = tag >>> 3;
            int wire = tag & 7;
            switch (field) {
                case 1: videoId = reader.readString(wire); break;
                case 2: reader.skip(wire); break;
                case 3: endTimeMs = reader.readVarint(); break;
                case 9: endTimeTicks = reader.readVarint(); break;
                case 10: endTimeTimescale = reader.readVarint(); break;
                default: reader.skip(wire); break;
            }
        }
        if (!videoId.isEmpty() && !stream.videoId.equals(videoId)) return;
        if (endTimeMs <= 0 && endTimeTicks > 0 && endTimeTimescale > 0) {
            endTimeMs = (long) ((double) endTimeTicks * 1000d / endTimeTimescale);
        }
        if (endTimeMs > responseDurationMs) responseDurationMs = endTimeMs;
    }

    private void readRedirect(byte[] payload) throws IOException {
        ProtoReader reader = new ProtoReader(payload);
        while (reader.hasRemaining()) {
            int tag = reader.readTag();
            int field = tag >>> 3;
            int wire = tag & 7;
            if (field == 1) {
                String newUrl = reader.readString(wire);
                String safeUrl = YouTubeStreamResolver.safeYouTubeMediaUrl(newUrl);
                if (safeUrl.isEmpty()) throw new IOException("YouTube sent an invalid SABR redirect.");
                streamingUrl = safeUrl;
            } else reader.skip(wire);
        }
    }

    private IOException readSabrError(byte[] payload) throws IOException {
        ProtoReader reader = new ProtoReader(payload);
        String type = "";
        int code = 0;
        while (reader.hasRemaining()) {
            int tag = reader.readTag();
            int field = tag >>> 3;
            int wire = tag & 7;
            if (field == 1) type = reader.readString(wire);
            else if (field == 2) code = (int) reader.readVarint();
            else reader.skip(wire);
        }
        String message = "YouTube SABR rejected the stream";
        if (!type.isEmpty()) message += " (" + type + (code == 0 ? "" : ", code " + code) + ")";
        else if (code != 0) message += " (code " + code + ")";
        return new IOException(message + ". The video may require a supported player profile or proof-of-origin token.");
    }

    private void readStreamProtectionStatus(byte[] payload) throws IOException {
        ProtoReader reader = new ProtoReader(payload);
        while (reader.hasRemaining()) {
            int tag = reader.readTag();
            int field = tag >>> 3;
            int wire = tag & 7;
            if (field == 1) {
                long status = reader.readVarint();
                protectionTokenRejected = status == 2 || status == 3;
            } else reader.skip(wire);
        }
    }

    private void readSabrContextUpdate(byte[] payload) throws IOException {
        ProtoReader reader = new ProtoReader(payload);
        int type = -1;
        byte[] value = null;
        boolean sendByDefault = false;
        int writePolicy = 0;
        while (reader.hasRemaining()) {
            int tag = reader.readTag();
            int field = tag >>> 3;
            int wire = tag & 7;
            switch (field) {
                case 1: type = (int) reader.readVarint(); break;
                case 3: value = reader.readBytes(); break;
                case 4: sendByDefault = reader.readVarint() != 0; break;
                case 5: writePolicy = (int) reader.readVarint(); break;
                default: reader.skip(wire); break;
            }
        }
        if (type < 0 || value == null || value.length == 0) return;
        if (writePolicy != 2 || !contexts.containsKey(type)) {
            contexts.put(type, new SabrContext(type, value));
        }
        if (sendByDefault) activeContextTypes.add(type);
    }

    private void readSabrContextPolicy(byte[] payload) throws IOException {
        ProtoReader reader = new ProtoReader(payload);
        while (reader.hasRemaining()) {
            int tag = reader.readTag();
            int field = tag >>> 3;
            int wire = tag & 7;
            if (field >= 1 && field <= 3 && wire == 0) {
                applyContextPolicy(field, (int) reader.readVarint());
            } else if (field >= 1 && field <= 3 && wire == 2) {
                ProtoReader packed = new ProtoReader(reader.readBytes());
                while (packed.hasRemaining()) {
                    applyContextPolicy(field, (int) packed.readVarint());
                }
            } else reader.skip(wire);
        }
    }

    private void applyContextPolicy(int policy, int type) {
        if (policy == 1) activeContextTypes.add(type);
        else if (policy == 2) activeContextTypes.remove(type);
        else if (policy == 3) {
            contexts.remove(type);
            activeContextTypes.remove(type);
        }
    }

    private static int parseFormatIdItag(byte[] payload) throws IOException {
        ProtoReader reader = new ProtoReader(payload);
        while (reader.hasRemaining()) {
            int tag = reader.readTag();
            int field = tag >>> 3;
            int wire = tag & 7;
            if (field == 1) return (int) reader.readVarint();
            reader.skip(wire);
        }
        return -1;
    }

    private static long readUmpVarint(InputStream input) throws IOException {
        int first = input.read();
        if (first < 0) return -1L;
        int size = first < 128 ? 1 : first < 192 ? 2 : first < 224 ? 3 : first < 240 ? 4 : 5;
        int shift = size == 5 ? 0 : 8 - size;
        long value = size == 5 ? 0L : first & ((1L << shift) - 1L);
        for (int index = 1; index < size; index++) {
            int next = input.read();
            if (next < 0) throw new IOException("YouTube ended in the middle of a SABR UMP header.");
            value |= (long) (next & 0xff) << shift;
            shift += 8;
        }
        return value;
    }

    private static byte[] readExactly(InputStream input, int length) throws IOException {
        byte[] result = new byte[length];
        int offset = 0;
        while (offset < length) {
            int count = input.read(result, offset, length - offset);
            if (count < 0) throw new IOException("YouTube ended in the middle of a SABR UMP part.");
            offset += count;
        }
        return result;
    }

    private static byte[] readLimited(InputStream input, int limit) throws IOException {
        try (InputStream source = input; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[1024];
            int total = 0;
            int count;
            while ((count = source.read(buffer)) != -1) {
                total += count;
                if (total > limit) break;
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }

    static final class SabrSegment {
        final int itag;
        final boolean initialization;
        final long segmentNumber;
        final long startTimeMs;
        final long durationMs;
        final long byteStart;
        final String dedupeKey;
        final byte[] bytes;

        SabrSegment(int itag, boolean initialization, long segmentNumber, long startTimeMs,
                    long durationMs, long byteStart, String dedupeKey, byte[] bytes) {
            this.itag = itag;
            this.initialization = initialization;
            this.segmentNumber = segmentNumber;
            this.startTimeMs = startTimeMs;
            this.durationMs = durationMs;
            this.byteStart = byteStart;
            this.dedupeKey = dedupeKey;
            this.bytes = bytes;
        }
    }

    private static final class PendingSegment {
        final int itag;
        final int headerId;
        final boolean initialization;
        final long segmentNumber;
        final long startMs;
        final long durationMs;
        final long byteStart;
        final long expectedLength;
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

        PendingSegment(int itag, int headerId, boolean initialization, long segmentNumber,
                       long startMs, long durationMs, long byteStart, long expectedLength) {
            this.itag = itag;
            this.headerId = headerId;
            this.initialization = initialization;
            this.segmentNumber = segmentNumber;
            this.startMs = startMs;
            this.durationMs = durationMs;
            this.byteStart = byteStart;
            this.expectedLength = expectedLength;
        }
    }

    private static final class SabrContext {
        final int type;
        final byte[] value;

        SabrContext(int type, byte[] value) {
            this.type = type;
            this.value = value;
        }
    }

    /** Minimal proto2 wire encoder for the SABR request messages used by this client. */
    static final class ProtoWriter {
        private final ByteArrayOutputStream output = new ByteArrayOutputStream();

        void int32(int field, int value) {
            tag(field, 0);
            varint(value);
        }

        void uint64(int field, long value) {
            tag(field, 0);
            varint(value);
        }

        void bool(int field, boolean value) {
            if (!value) return;
            tag(field, 0);
            varint(1);
        }

        void float32(int field, float value) {
            tag(field, 5);
            int bits = Float.floatToRawIntBits(value);
            output.write(bits & 0xff);
            output.write((bits >>> 8) & 0xff);
            output.write((bits >>> 16) & 0xff);
            output.write((bits >>> 24) & 0xff);
        }

        void string(int field, String value) {
            if (value == null || value.isEmpty()) return;
            bytes(field, value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }

        void message(int field, byte[] value) {
            if (value == null || value.length == 0) return;
            bytes(field, value);
        }

        void bytes(int field, byte[] value) {
            if (value == null || value.length == 0) return;
            tag(field, 2);
            varint(value.length);
            output.write(value, 0, value.length);
        }

        byte[] toByteArray() {
            return output.toByteArray();
        }

        private void tag(int field, int wireType) {
            varint(((long) field << 3) | wireType);
        }

        private void varint(long value) {
            while ((value & ~0x7fL) != 0L) {
                output.write((int) ((value & 0x7fL) | 0x80L));
                value >>>= 7;
            }
            output.write((int) value);
        }
    }

    private static final class ProtoReader {
        private final byte[] bytes;
        private int position;

        ProtoReader(byte[] bytes) {
            this.bytes = bytes == null ? new byte[0] : bytes;
        }

        boolean hasRemaining() { return position < bytes.length; }

        int readTag() throws IOException {
            long value = readVarint();
            if (value == 0 || value > Integer.MAX_VALUE) throw new IOException("Invalid SABR protobuf tag.");
            return (int) value;
        }

        long readVarint() throws IOException {
            long value = 0L;
            for (int shift = 0; shift < 64; shift += 7) {
                if (position >= bytes.length) throw new IOException("Truncated SABR protobuf value.");
                int next = bytes[position++] & 0xff;
                value |= (long) (next & 0x7f) << shift;
                if ((next & 0x80) == 0) return value;
            }
            throw new IOException("Invalid SABR protobuf varint.");
        }

        byte[] readBytes() throws IOException {
            long length = readVarint();
            if (length < 0 || length > bytes.length - position) throw new IOException("Invalid SABR protobuf field length.");
            byte[] result = new byte[(int) length];
            System.arraycopy(bytes, position, result, 0, (int) length);
            position += (int) length;
            return result;
        }

        String readString(int wireType) throws IOException {
            if (wireType != 2) throw new IOException("Invalid wire type for a SABR string field.");
            return new String(readBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }

        void skip(int wireType) throws IOException {
            switch (wireType) {
                case 0: readVarint(); break;
                case 1:
                    skipBytes(8);
                    break;
                case 2:
                    long length = readVarint();
                    if (length < 0 || length > bytes.length - position) throw new IOException("Invalid SABR protobuf field length.");
                    skipBytes((int) length);
                    break;
                case 5:
                    skipBytes(4);
                    break;
                default:
                    throw new IOException("Unsupported SABR protobuf wire type " + wireType + ".");
            }
        }

        private void skipBytes(int count) throws IOException {
            if (count < 0 || count > bytes.length - position) throw new IOException("Truncated SABR protobuf field.");
            position += count;
        }
    }
}
