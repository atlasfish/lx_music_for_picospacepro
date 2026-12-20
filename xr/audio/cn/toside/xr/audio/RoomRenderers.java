package cn.toside.xr.audio;

import android.content.Context;
import androidx.media3.common.C;
import androidx.media3.common.audio.AudioProcessor;
import androidx.media3.common.audio.BaseAudioProcessor;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.audio.AudioSink;
import androidx.media3.exoplayer.audio.DefaultAudioSink;
import androidx.media3.exoplayer.audio.ForwardingAudioSink;
import java.nio.ByteBuffer;

@UnstableApi
public final class RoomRenderers extends DefaultRenderersFactory {
    public RoomRenderers(Context context) { super(context); }

    @Override protected AudioSink buildAudioSink(Context context, boolean floats, boolean audioParams) {
        MusicProcessor processor = new MusicProcessor();
        AudioSink output = new DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(floats)
            .setEnableAudioTrackPlaybackParams(audioParams)
            .setAudioProcessors(new AudioProcessor[]{processor})
            .build();
        // Observe the timestamps Media3 already provides on its playback
        // thread. The scene never calls a player API from the render thread.
        return new ForwardingAudioSink(output) {
            @Override public boolean handleBuffer(ByteBuffer buffer, long timeUs, int accessUnits)
                    throws AudioSink.InitializationException, AudioSink.WriteException {
                processor.timeUs = timeUs;
                return super.handleBuffer(buffer, timeUs, accessUnits);
            }

            @Override public long getCurrentPositionUs(boolean ended) {
                long position = super.getCurrentPositionUs(ended);
                if (position != AudioSink.CURRENT_POSITION_NOT_SET && processor.mix != null) {
                    processor.mix.meter.advanceTo(position);
                }
                return position;
            }
        };
    }

    private static final class MusicProcessor extends BaseAudioProcessor {
        private RoomMix mix;
        private long timeUs;

        @Override public AudioFormat onConfigure(AudioFormat input) {
            if (input.encoding != C.ENCODING_PCM_16BIT || input.channelCount > 2 ||
                input.channelCount < 1) return AudioFormat.NOT_SET;
            return new AudioFormat(input.sampleRate, 2, C.ENCODING_PCM_16BIT);
        }

        @Override public void queueInput(ByteBuffer input) {
            if (!input.hasRemaining()) return;
            int frames = input.remaining() / inputAudioFormat.bytesPerFrame;
            ByteBuffer out = replaceOutputBuffer(frames * 4);
            if (mix == null || mix.sampleRate != inputAudioFormat.sampleRate)
                mix = new RoomMix(inputAudioFormat.sampleRate);
            mix.meter.beginBuffer(timeUs);
            mix.process(input, out, inputAudioFormat.channelCount);
            out.flip();
        }
        @Override protected void onFlush() {
            // Drop old audio tails on an explicit seek or track change.
            mix = null;
            RoomMix.clearMeter();
        }
    }
}
