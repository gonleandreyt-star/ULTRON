package com.ultron.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import com.google.mediapipe.tasks.audio.audioclassifier.AudioClassifier;
import com.google.mediapipe.tasks.audio.audioclassifier.AudioClassifierResult;
import com.google.mediapipe.tasks.audio.core.RunningMode;
import com.google.mediapipe.tasks.components.containers.AudioData;
import com.google.mediapipe.tasks.components.containers.Category;
import com.google.mediapipe.tasks.components.containers.ClassificationResult;
import com.google.mediapipe.tasks.components.containers.Classifications;
import com.google.mediapipe.tasks.core.BaseOptions;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

// OUVIDOS DE SENTINELA: junto com o modo escuta, o ULTRON reconhece sons do ambiente, offline (YAMNet, 521 sons):
// campainha, batida na porta, alarme de fumaça, sirene, vidro quebrando, bebê chorando, grito, cachorro latindo,
// buzina, telefone tocando, explosão. Avisa na hora, em voz e notificação, sem repetir o mesmo som por 2 minutos.
// "Liga/desliga os ouvidos de sentinela", "o que você ouviu por aí?". Precisa do modo escuta ligado.
public class Ouvidos {
  private static final int TAXA = 16000;
  private static final int JANELA = 15600; // 0,975 s: o tamanho que o YAMNet ouve de cada vez
  private static final long SILENCIO_MESMO_SOM = 2 * 60000L;
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern LIGAR = Pattern.compile(U + "(liga|ativa|desliga|desativa)(?:r)? (?:os )?(?:ouvidos(?: de sentinela)?|sentinela de sons|ouvido)[.!]*$");
  private static final Pattern RELATO = Pattern.compile("\\bo que voce ouviu (?:por ai|na casa|no ambiente|hoje)\\b|\\bque sons? voce ouviu\\b");

  /** Nome do som no YAMNet → [aviso falado, nível (2 = perigo, 1 = atenção)]. */
  private static final Map<String, String[]> SONS = new HashMap<>();

  static {
    SONS.put("Doorbell", new String[]{"Campainha, chefe. Tem alguém na porta.", "1"});
    SONS.put("Ding-dong", new String[]{"Campainha, chefe. Tem alguém na porta.", "1"});
    SONS.put("Knock", new String[]{"Batida na porta, chefe.", "1"});
    SONS.put("Smoke detector, smoke alarm", new String[]{"Alarme de fumaça tocando, chefe! Confira agora.", "2"});
    SONS.put("Fire alarm", new String[]{"Alarme de incêndio, chefe! Confira agora.", "2"});
    SONS.put("Siren", new String[]{"Sirene por perto, chefe.", "1"});
    SONS.put("Civil defense siren", new String[]{"Sirene de alerta, chefe! Fique atento.", "2"});
    SONS.put("Shatter", new String[]{"Ouvi vidro quebrando, chefe!", "2"});
    SONS.put("Glass", new String[]{"Barulho de vidro, chefe.", "1"});
    SONS.put("Baby cry, infant cry", new String[]{"Bebê chorando, chefe.", "1"});
    SONS.put("Screaming", new String[]{"Ouvi um grito, chefe!", "2"});
    SONS.put("Bark", new String[]{"Cachorro latindo, chefe.", "1"});
    SONS.put("Vehicle horn, car horn, honking", new String[]{"Buzina insistente lá fora, chefe.", "1"});
    SONS.put("Telephone bell ringing", new String[]{"Telefone tocando, chefe.", "1"});
    SONS.put("Explosion", new String[]{"Ouvi uma explosão, chefe!", "2"});
    SONS.put("Gunshot, gunfire", new String[]{"Som parecido com tiro, chefe! Cuidado.", "2"});
    SONS.put("Water tap, faucet", new String[]{"Torneira aberta faz um tempo, chefe.", "1"});
    SONS.put("Boiling", new String[]{"Algo fervendo, chefe. Confira o fogão.", "1"});
    SONS.put("Microwave oven", new String[]{"O micro-ondas apitou, chefe.", "1"});
  }

  private static final ExecutorService FILA = Executors.newSingleThreadExecutor();
  private static AudioClassifier classificador;
  private static boolean quebrou = false;
  private static final float[] janela = new float[JANELA];
  private static int cheio = 0;
  private static volatile boolean ocupado = false;
  private static final Map<String, Long> ultimoAviso = new HashMap<>();

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static boolean ligados(Context c) {
    return prefs(c).getBoolean("ouvidos", false);
  }

  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    java.util.regex.Matcher m = LIGAR.matcher(t);
    if (m.find()) {
      boolean ligar = m.group(1).matches("liga|ativa");
      prefs(c).edit().putBoolean("ouvidos", ligar).apply();
      if (!ligar) return "Ouvidos de sentinela desligados, chefe.";
      return Escuta.ligada(c) ? "Ouvidos de sentinela ligados. Campainha, alarme, vidro, grito, bebê: eu escuto e te aviso, chefe."
          : "Ouvidos ligados, mas eles trabalham junto com o modo escuta, que está desligado. Diga: liga o modo escuta.";
    }
    if (RELATO.matcher(t).find()) {
      String r = prefs(c).getString("ouvidos_ultimo", "");
      return r.isEmpty() ? "Nenhum som importante por aqui ainda, chefe." : "O último som que me chamou atenção: " + r;
    }
    return null;
  }

  /** Recebe o áudio do modo escuta (0,1 s por vez) e classifica a cada ~1 segundo. */
  static void alimentar(Context c, short[] buf, int n) {
    if (quebrou || !ligados(c)) return;
    synchronized (janela) {
      int k = Math.min(n, JANELA - cheio);
      for (int i = 0; i < k; i++) janela[cheio + i] = buf[i] / 32768f;
      cheio += k;
      if (cheio < JANELA || ocupado) {
        if (cheio >= JANELA) cheio = 0; // ainda classificando o anterior: descarta este pedaço
        return;
      }
      final float[] copia = janela.clone();
      cheio = 0;
      ocupado = true;
      final Context app = c.getApplicationContext();
      FILA.execute(() -> {
        try {
          classificar(app, copia);
        } catch (Throwable e) {
          quebrou = true; // sem o modelo ou sem a biblioteca: desliga em silêncio
          prefs(app).edit().putString("ouvidos_erro", e.getClass().getSimpleName() + ": " + e.getMessage()).apply();
        } finally {
          ocupado = false;
        }
      });
    }
  }

  private static void classificar(Context c, float[] amostras) {
    if (classificador == null) {
      AudioClassifier.AudioClassifierOptions op = AudioClassifier.AudioClassifierOptions.builder()
          .setBaseOptions(BaseOptions.builder().setModelAssetPath("yamnet.tflite").build())
          .setRunningMode(RunningMode.AUDIO_CLIPS)
          .setMaxResults(5)
          .setScoreThreshold(0.3f)
          .build();
      classificador = AudioClassifier.createFromOptions(c, op);
    }
    AudioData dados = AudioData.create(AudioData.AudioDataFormat.builder().setNumOfChannels(1).setSampleRate(TAXA).build(), JANELA);
    dados.load(amostras);
    AudioClassifierResult r = classificador.classify(dados);
    for (ClassificationResult cr : r.classificationResults()) {
      for (Classifications cl : cr.classifications()) {
        for (Category cat : cl.categories()) {
          String[] aviso = SONS.get(cat.categoryName());
          if (aviso == null) continue;
          float minimo = aviso[1].equals("2") ? 0.45f : 0.55f;
          if (cat.score() < minimo) continue;
          avisar(c, cat.categoryName(), aviso);
          return;
        }
      }
    }
  }

  private static void avisar(Context c, String som, String[] aviso) {
    long agora = System.currentTimeMillis();
    Long antes = ultimoAviso.get(som);
    if (antes != null && agora - antes < SILENCIO_MESMO_SOM) return;
    ultimoAviso.put(som, agora);
    String hora = new java.text.SimpleDateFormat("HH:mm", Locale.ROOT).format(new java.util.Date());
    prefs(c).edit().putString("ouvidos_ultimo", aviso[0] + " (às " + hora + ")").apply();
    if (Fantasma.ativo(c) && aviso[1].equals("1")) return; // modo fantasma: só perigo passa
    Proativo.notificar(c, 6363, aviso[1].equals("2") ? "ULTRON: ALERTA" : "ULTRON: ouvidos de sentinela", aviso[0],
        new Intent(c, MainActivity.class));
    Proativo.dizer(c, aviso[0], () -> { });
  }
}
