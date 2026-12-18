package com.patrickbuhagiar.youtv;

import android.net.Uri;

import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.dash.DashMediaSource;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.extractor.DefaultExtractorsFactory;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Builds native Media3 sources for YouTube direct, manifest, and SABR responses. */
@UnstableApi
final class YouTubeMediaSourceFactory {
    private YouTubeMediaSourceFactory() { }

    static MediaSource create(YouTubeStreamResolver.ResolvedStream stream,
                              int maxVideoHeight) throws IOException {
        DefaultHttpDataSource.Factory httpFactory = httpFactory(stream);
        switch (stream.type) {
            case DASH:
                return new DashMediaSource.Factory(httpFactory)
                        .createMediaSource(new MediaItem.Builder()
                                .setUri(stream.dashManifestUrl)
                                .setMimeType(MimeTypes.APPLICATION_MPD)
                                .build());
            case HLS:
                return new HlsMediaSource.Factory(httpFactory)
                        .createMediaSource(new MediaItem.Builder()
                                .setUri(stream.hlsManifestUrl)
                                .setMimeType(MimeTypes.APPLICATION_M3U8)
                                .build());
            case ADAPTIVE_FORMATS:
                return createAdaptiveDirectSource(stream, maxVideoHeight, httpFactory);
            case SABR:
                return createSabrSource(stream, maxVideoHeight);
            case PROGRESSIVE:
            default:
                YouTubeStreamResolver.Format progressive = stream.bestProgressive(maxVideoHeight);
                if (progressive == null || progressive.url.isEmpty()) {
                    throw new IOException("YouTube returned no usable progressive format.");
                }
                return createProgressive(httpFactory, progressive.url, null);
        }
    }

    private static MediaSource createAdaptiveDirectSource(
            YouTubeStreamResolver.ResolvedStream stream, int maxVideoHeight,
            DefaultHttpDataSource.Factory httpFactory) throws IOException {
        YouTubeStreamResolver.Format video = stream.bestVideo(maxVideoHeight);
        YouTubeStreamResolver.Format audio = stream.bestAudio();
        if (video == null || video.url.isEmpty() || audio == null || audio.url.isEmpty()) {
            throw new IOException("YouTube did not return usable audio and video URLs.");
        }
        MediaSource videoSource = createProgressive(httpFactory, video.url, null);
        MediaSource audioSource = createProgressive(httpFactory, audio.url, null);
        return new MergingMediaSource(true, true, videoSource, audioSource);
    }

    private static MediaSource createSabrSource(YouTubeStreamResolver.ResolvedStream stream,
                                               int maxVideoHeight) throws IOException {
        YouTubeStreamResolver.Format video = stream.bestVideo(maxVideoHeight);
        YouTubeStreamResolver.Format audio = stream.bestAudio();
        if (video == null || audio == null || video.itag < 0 || audio.itag < 0) {
            throw new IOException("YouTube did not provide a selectable SABR audio/video format.");
        }

        YouTubeSabrSession session = new YouTubeSabrSession(stream, video, audio);
        MediaItem videoItem = MediaItem.fromUri(Uri.parse(
                "youtv-sabr://" + stream.videoId + "/video/" + video.itag));
        MediaItem audioItem = MediaItem.fromUri(Uri.parse(
                "youtv-sabr://" + stream.videoId + "/audio/" + audio.itag));
        MediaSource videoSource = new ProgressiveMediaSource.Factory(
                new YouTubeSabrDataSource.Factory(session, video), new DefaultExtractorsFactory())
                .createMediaSource(videoItem);
        MediaSource audioSource = new ProgressiveMediaSource.Factory(
                new YouTubeSabrDataSource.Factory(session, audio), new DefaultExtractorsFactory())
                .createMediaSource(audioItem);
        return new MergingMediaSource(true, true, videoSource, audioSource);
    }

    private static MediaSource createProgressive(DataSource.Factory dataSourceFactory,
                                                 String url, String mimeType) {
        MediaItem.Builder item = new MediaItem.Builder().setUri(url);
        if (mimeType != null && !mimeType.isEmpty()) item.setMimeType(mimeType);
        return new ProgressiveMediaSource.Factory(dataSourceFactory, new DefaultExtractorsFactory())
                .createMediaSource(item.build());
    }

    private static DefaultHttpDataSource.Factory httpFactory(
            YouTubeStreamResolver.ResolvedStream stream) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Origin", "https://www.youtube.com");
        headers.put("Referer", "https://www.youtube.com/watch?v=" + stream.videoId);
        headers.put("Accept", "*/*");
        headers.put("X-YouTube-Client-Name", Integer.toString(stream.profile.clientId));
        headers.put("X-YouTube-Client-Version", stream.profile.version);
        if (!stream.visitorData.isEmpty()) {
            headers.put("X-Goog-Visitor-Id", stream.visitorData);
        }
        return new DefaultHttpDataSource.Factory()
                .setUserAgent(stream.profile.userAgent())
                .setAllowCrossProtocolRedirects(true)
                .setDefaultRequestProperties(headers);
    }
}
