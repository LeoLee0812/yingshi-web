package site.leolee.hangul;

import android.content.Intent;
import android.os.Bundle;
import android.os.RemoteException;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;
import java.util.ArrayList;
import java.util.Collections;

/**
 * 系统级语音识别服务：投影仪出厂没有，装上后 YouTube 等 App 自己的麦克风按钮也能用。
 * 语言让识别端自己判断，韩语、中文、英文都行。
 */
public class VoiceService extends RecognitionService {
    private Dictation now;

    @Override
    protected void onStartListening(Intent intent, Callback cb) {
        drop();
        final Dictation[] me = new Dictation[1];
        me[0] = now = Dictation.start(this, "auto", new Dictation.Listener() {
            private void send(Call c) { try { c.run(); } catch (RemoteException ignored) { } }
            private void done() { if (now == me[0]) now = null; }
            @Override public void onLevel(float v) { send(() -> cb.rmsChanged(v * 12 - 2)); }
            @Override public void onSpeech() { send(cb::beginningOfSpeech); }
            @Override public void onThinking() { send(cb::endOfSpeech); }
            @Override public void onText(String text) {
                done();
                if (text.isEmpty()) { send(() -> cb.error(SpeechRecognizer.ERROR_NO_MATCH)); return; }
                Bundle b = new Bundle();
                b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(Collections.singletonList(text)));
                b.putFloatArray(SpeechRecognizer.CONFIDENCE_SCORES, new float[]{1f});
                send(() -> cb.results(b));
            }
            @Override public void onError(int code) {
                done();
                send(() -> cb.error(code == Dictation.ERR_SILENT ? SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                        : code == Dictation.ERR_MIC ? SpeechRecognizer.ERROR_AUDIO
                        : code == Dictation.ERR_NET ? SpeechRecognizer.ERROR_NETWORK : SpeechRecognizer.ERROR_SERVER));
            }
        });
        try { cb.readyForSpeech(new Bundle()); } catch (RemoteException ignored) { }
    }

    private interface Call { void run() throws RemoteException; }

    private void drop() { if (now != null) { now.cancel(); now = null; } }

    @Override protected void onStopListening(Callback cb) { if (now != null) now.stop(); }
    @Override protected void onCancel(Callback cb) { drop(); }
    @Override public void onDestroy() { drop(); super.onDestroy(); }
}
