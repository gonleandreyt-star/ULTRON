package com.ultron.app;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;

import org.vosk.Recognizer;
import org.vosk.android.RecognitionListener;

// Um microfone, dois ouvidos: o mesmo áudio do modo escuta vai para o reconhecedor do nome ("Ultron", Vosk)
// e, quando ligados, para os Ouvidos de sentinela (sons do ambiente). Faz o papel do SpeechService do Vosk.
public class OuvidoDuplo {
  private static final int TAXA = 16000;
  private final Recognizer reconhecedor;
  private final Context contexto;
  private final Handler ui = new Handler(Looper.getMainLooper());
  private volatile boolean rodando = false;
  private Thread fio;

  public OuvidoDuplo(Recognizer r, float taxa) {
    this(r, taxa, null);
  }

  public OuvidoDuplo(Recognizer r, float taxa, Context c) {
    reconhecedor = r;
    contexto = c;
  }

  public void startListening(RecognitionListener ouvinte) {
    if (rodando) return;
    rodando = true;
    fio = new Thread(() -> laco(ouvinte), "ouvido-duplo");
    fio.start();
  }

  private void laco(RecognitionListener ouvinte) {
    AudioRecord rec = null;
    try {
      int min = AudioRecord.getMinBufferSize(TAXA, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
      rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, TAXA, AudioFormat.CHANNEL_IN_MONO,
          AudioFormat.ENCODING_PCM_16BIT, Math.max(min, TAXA * 2));
      if (rec.getState() != AudioRecord.STATE_INITIALIZED) throw new Exception("microfone indisponível");
      rec.startRecording();
      short[] buf = new short[TAXA / 10]; // 0,1 s
      while (rodando) {
        int n = rec.read(buf, 0, buf.length);
        if (n <= 0) continue;
        if (contexto != null) Ouvidos.alimentar(contexto, buf, n); // sons do ambiente
        boolean fim = reconhecedor.acceptWaveForm(buf, n);
        final String json = fim ? reconhecedor.getResult() : reconhecedor.getPartialResult();
        if (fim) ui.post(() -> {
          if (rodando) ouvinte.onResult(json);
        });
        else ui.post(() -> {
          if (rodando) ouvinte.onPartialResult(json);
        });
      }
    } catch (Exception e) {
      if (rodando) ui.post(() -> ouvinte.onError(e));
    } finally {
      if (rec != null) {
        try {
          rec.stop();
        } catch (Exception ignorado) {
          // já parou
        }
        rec.release();
      }
      try {
        reconhecedor.close();
      } catch (Exception ignorado) {
        // já fechado
      }
    }
  }

  public boolean stop() {
    rodando = false;
    return true;
  }

  public void shutdown() {
    rodando = false;
    try {
      if (fio != null) fio.join(500);
    } catch (InterruptedException ignorado) {
      // segue
    }
  }
}
