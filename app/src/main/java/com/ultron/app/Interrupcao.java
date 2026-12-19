package com.ultron.app;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.AssetManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.regex.Pattern;

// INTERROMPER NO MEIO DA FALA, como o Tony faz com o Jarvis: enquanto o ULTRON fala, ele continua ouvindo
// (offline, com o cancelamento de eco do celular para não ouvir a própria voz). Se você disser "Ultron", "chega",
// "pera", "espera" ou "silêncio", ele para na hora e já escuta o que você quer.
// Com a trava "só obedece minha voz" ligada, só a SUA voz interrompe (a voz dele nunca passa nessa trava).
// "Liga/desliga a interrupção".
public class Interrupcao {
  private static final String GRAMATICA = "[\"ultron\", \"ultra\", \"chega\", \"pera\", \"espera\", \"silencio\", \"[unk]\"]";
  private static final String[] PALAVRAS = {"ultron", "ultra", "chega", "pera", "espera", "silencio"};
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern LIGAR = Pattern.compile(U + "(liga|ativa|desliga|desativa)(?:r)? (?:a )?interrupcao[.!]*$");
  private static final Handler UI = new Handler(Looper.getMainLooper());
  private static volatile Model modelo;
  private static volatile int vez = 0; // cada fala nova ganha um número; o fio antigo percebe e sai

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static boolean ligada(Context c) {
    return prefs(c).getBoolean("interromper", true);
  }

  static String comando(Context c, String fala) {
    java.util.regex.Matcher m = LIGAR.matcher(Abridor.normalizar(fala.trim()));
    if (!m.find()) return null;
    boolean ligar = m.group(1).matches("liga|ativa");
    prefs(c).edit().putBoolean("interromper", ligar).apply();
    return ligar ? "Interrupção ligada. Pode me cortar no meio da frase dizendo chega, pera ou Ultron, chefe."
        : "Interrupção desligada. Agora eu termino de falar, chefe.";
  }

  /** Começa a ouvir enquanto ele fala. "aoInterromper" roda na thread da tela. */
  static void comecar(Context contexto, Runnable aoInterromper) {
    final Context c = contexto.getApplicationContext();
    if (!ligada(c) || c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return;
    final int minha = ++vez;
    new Thread(() -> {
      try {
        ouvir(c, aoInterromper, minha);
      } catch (Throwable ignorado) {
        // sem microfone ou sem modelo: só não dá para interromper
      }
    }).start();
  }

  /** Ele terminou de falar (ou você tocou na tela): para de ouvir. */
  static void parar() {
    vez++;
  }

  private static void ouvir(Context c, Runnable aoInterromper, int minha) throws Exception {
    if (modelo == null) {
      synchronized (Interrupcao.class) {
        if (modelo == null) modelo = new Model(pastaDoModelo(c).getAbsolutePath());
      }
    }
    if (minha != vez) return;
    int taxa = 16000;
    int min = AudioRecord.getMinBufferSize(taxa, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
    AudioRecord rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, taxa,
        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, taxa));
    AcousticEchoCanceler eco = null;
    NoiseSuppressor ruido = null;
    Recognizer r = null;
    try {
      if (AcousticEchoCanceler.isAvailable()) {
        eco = AcousticEchoCanceler.create(rec.getAudioSessionId());
        if (eco != null) eco.setEnabled(true);
      }
      if (NoiseSuppressor.isAvailable()) {
        ruido = NoiseSuppressor.create(rec.getAudioSessionId());
        if (ruido != null) ruido.setEnabled(true);
      }
      r = VozDono.reconhecedor(c, modelo, GRAMATICA);
      rec.startRecording();
      long inicio = SystemClock.uptimeMillis();
      short[] buf = new short[1600]; // 0,1 s
      boolean ouviuPalavra = false;
      while (minha == vez) {
        int n = rec.read(buf, 0, buf.length);
        if (n <= 0) continue;
        if (SystemClock.uptimeMillis() - inicio < 700) continue; // o comecinho da fala dele não conta
        boolean fim = r.acceptWaveForm(buf, n);
        String json = fim ? r.getResult() : r.getPartialResult();
        if (!temPalavra(json)) {
          if (fim) ouviuPalavra = false;
          continue;
        }
        ouviuPalavra = true;
        if (VozDono.ligada(c)) {
          // com a trava de voz, só decide no fim da palavra, quando vem a impressão de voz
          if (!fim) continue;
          if (!VozDono.permite(c, json)) {
            ouviuPalavra = false;
            continue;
          }
        }
        if (ouviuPalavra && minha == vez) {
          vez++;
          UI.post(aoInterromper);
        }
      }
    } finally {
      try {
        rec.stop();
      } catch (Exception ignorado) {
        // já parou
      }
      rec.release();
      if (eco != null) eco.release();
      if (ruido != null) ruido.release();
      if (r != null) r.close();
    }
  }

  private static boolean temPalavra(String json) {
    if (json == null) return false;
    String t = Abridor.normalizar(json.replaceAll("\"(partial|text|spk|spk_frames)\"\\s*:", " ").replace("[unk]", " "));
    for (String p : PALAVRAS) if (t.matches("(?s).*\\b" + p + "\\b.*")) return true;
    return false;
  }

  /** O mesmo modelo de voz do modo escuta (copia da pasta assets uma vez só). */
  private static File pastaDoModelo(Context c) throws Exception {
    File destino = new File(c.getFilesDir(), "modelo-pt");
    File pronto = new File(destino, ".pronto");
    if (pronto.exists()) return destino;
    copiar(c.getAssets(), "modelo-pt", destino);
    pronto.createNewFile();
    return destino;
  }

  private static void copiar(AssetManager am, String origem, File destino) throws Exception {
    String[] filhos = am.list(origem);
    if (filhos == null || filhos.length == 0) {
      File pai = destino.getParentFile();
      if (pai != null) pai.mkdirs();
      try (InputStream in = am.open(origem); OutputStream out = new FileOutputStream(destino)) {
        byte[] b = new byte[16384];
        int k;
        while ((k = in.read(b)) > 0) out.write(b, 0, k);
      }
      return;
    }
    destino.mkdirs();
    for (String f : filhos) copiar(am, origem + "/" + f, new File(destino, f));
  }
}
