package com.ultron.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// VOZ PRÓPRIA: a voz do ULTRON roda dentro do celular. Sem Google, sem ElevenLabs, sem internet.
// Motor offline (sherpa-onnx + voz "Cadu") e por cima o FiltroVoz, afinado com a voz de referência do chefe.
// Fala frase por frase: começa a falar enquanto ainda prepara o resto.
// Comandos: "usa sua voz própria", "usa o ElevenLabs", "voz mais grave/aguda", "mais/menos robótico",
// "mais/menos eco", "fala mais rápido/devagar", "volta a voz ao normal", "como está sua voz".
public class VozPropria {
  private static final String PASTA = "voz-propria";
  private static final Handler UI = new Handler(Looper.getMainLooper());
  private static final ExecutorService FILA = Executors.newSingleThreadExecutor();
  private static final ExecutorService PREPARO = Executors.newSingleThreadExecutor();
  private static OfflineTts motor;
  private static int taxa = 22050;
  private static volatile boolean quebrou = false;
  private static volatile String motivo = "";
  private static volatile int pedido = 0;
  private static volatile AudioTrack trilha;
  private static Boolean instalada;

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  /** A voz veio dentro desta versão do app? */
  static boolean instalada(Context c) {
    if (instalada == null) {
      try {
        String[] l = c.getAssets().list(PASTA);
        instalada = l != null && Arrays.asList(l).contains("modelo.onnx");
      } catch (Exception e) {
        instalada = false;
      }
    }
    return instalada;
  }

  /** Usar a voz própria agora? (ligada por padrão quando ela vem no app) */
  static boolean ativa(Context c) {
    return !quebrou && instalada(c) && prefs(c).getBoolean("vp_ligada", true);
  }

  /** O chefe pediu a voz do Google: pula o ElevenLabs também. */
  static boolean forcaGoogle(Context c) {
    return prefs(c).getBoolean("vp_google", false);
  }

  static FiltroVoz.Ajuste ajuste(Context c) {
    SharedPreferences p = prefs(c);
    FiltroVoz.Ajuste a = new FiltroVoz.Ajuste();
    a.tom = p.getFloat("vp_tom", a.tom);
    a.robo = p.getInt("vp_robo", a.robo);
    a.eco = p.getInt("vp_eco", a.eco);
    a.velocidade = p.getFloat("vp_vel", a.velocidade);
    return a;
  }

  /** Carrega o motor antes de precisar (a primeira fala fica rápida). */
  static void aquecer(Context c) {
    if (!ativa(c)) return;
    final Context app = c.getApplicationContext();
    FILA.execute(() -> carregar(app));
  }

  private static synchronized boolean carregar(Context c) {
    if (motor != null) return true;
    if (quebrou) return false;
    try {
      File dados = new File(c.getFilesDir(), "espeak-ng-data");
      File pronto = new File(dados, ".ultron-ok");
      if (!pronto.exists()) {
        copiar(c.getAssets(), PASTA + "/espeak-ng-data", dados);
        new FileOutputStream(pronto).close();
      }
      OfflineTtsConfig cfg = new OfflineTtsConfig();
      cfg.model.vits.model = PASTA + "/modelo.onnx";
      cfg.model.vits.tokens = PASTA + "/tokens.txt";
      cfg.model.vits.dataDir = dados.getAbsolutePath();
      cfg.model.numThreads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
      motor = new OfflineTts(c.getAssets(), cfg);
      taxa = motor.sampleRate();
      return true;
    } catch (Throwable t) { // inclui UnsatisfiedLinkError: biblioteca não veio no APK
      quebrou = true;
      motivo = t.getClass().getSimpleName() + ": " + t.getMessage();
      return false;
    }
  }

  private static void copiar(AssetManager am, String origem, File destino) throws Exception {
    String[] filhos = am.list(origem);
    if (filhos == null || filhos.length == 0) {
      File pai = destino.getParentFile();
      if (pai != null) pai.mkdirs();
      try (InputStream in = am.open(origem); OutputStream out = new FileOutputStream(destino)) {
        byte[] b = new byte[16384];
        int n;
        while ((n = in.read(b)) > 0) out.write(b, 0, n);
      }
      return;
    }
    destino.mkdirs();
    for (String f : filhos) copiar(am, origem + "/" + f, new File(destino, f));
  }

  /**
   * Fala o texto. "fim" quando acabar (na thread da tela); "falhou" se a voz própria não conseguir falar nada
   * (aí quem chamou usa outra voz). alarme = toca pelo volume do alarme (despertador).
   */
  static void falar(Context contexto, String texto, boolean alarme, Runnable fim, Runnable falhou) {
    final Context c = contexto.getApplicationContext();
    final int meu = ++pedido;
    pararTrilha();
    final FiltroVoz.Ajuste a = ajuste(c);
    FILA.execute(() -> {
      if (meu != pedido) return;
      if (!carregar(c)) {
        UI.post(falhou);
        return;
      }
      AudioTrack t = null;
      long escritos = 0;
      // quem prepara a próxima frase trabalha ENQUANTO a anterior toca: sem engasgo entre as frases
      final java.util.concurrent.LinkedBlockingQueue<short[]> pronto = new java.util.concurrent.LinkedBlockingQueue<>();
      final short[] FIM = new short[0];
      PREPARO.execute(() -> {
        try {
          for (String frase : frases(texto)) {
            if (meu != pedido) break;
            float[] s;
            synchronized (VozPropria.class) {
              s = motor.generate(frase, 0, FiltroVoz.velocidadeMotor(a));
            }
            if (s == null || s.length == 0) continue;
            s = FiltroVoz.aplicar(s, taxa, a);
            suavizar(s, taxa);
            short[] pcm = new short[s.length];
            for (int i = 0; i < s.length; i++) pcm[i] = (short) Math.max(-32768, Math.min(32767, Math.round(s[i] * 32767f)));
            pronto.offer(pcm);
          }
        } catch (Throwable e) {
          motivo = e.getClass().getSimpleName() + ": " + e.getMessage();
        } finally {
          pronto.offer(FIM);
        }
      });
      try {
        while (meu == pedido) {
          short[] pcm = pronto.poll(20, java.util.concurrent.TimeUnit.SECONDS);
          if (pcm == null || pcm == FIM) break;
          if (t == null) {
            t = novaTrilha(alarme);
            trilha = t;
            t.play();
          }
          int feito = 0;
          while (feito < pcm.length && meu == pedido) {
            int n = t.write(pcm, feito, pcm.length - feito);
            if (n <= 0) break;
            feito += n;
          }
          escritos += feito;
        }
        // espera o som acabar de sair do alto-falante
        if (t != null) {
          long limite = SystemClock.uptimeMillis() + escritos * 1000L / taxa + 3000;
          while (meu == pedido && SystemClock.uptimeMillis() < limite) {
            int pos = t.getPlaybackHeadPosition();
            if (pos >= escritos || t.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) break;
            SystemClock.sleep(40);
          }
        }
      } catch (Throwable e) {
        motivo = e.getClass().getSimpleName() + ": " + e.getMessage();
        if (t == null) {
          UI.post(falhou);
          return;
        }
      } finally {
        if (t != null) {
          try {
            t.stop();
          } catch (Exception ignorado) {
            // já parou
          }
          t.release();
          if (trilha == t) trilha = null;
        }
      }
      if (t == null && meu == pedido) {
        UI.post(falhou); // não saiu som nenhum
        return;
      }
      if (meu == pedido) UI.post(fim);
    });
  }

  private static AudioTrack novaTrilha(boolean alarme) {
    int min = AudioTrack.getMinBufferSize(taxa, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
    return new AudioTrack.Builder()
        .setAudioAttributes(new AudioAttributes.Builder()
            .setUsage(alarme ? AudioAttributes.USAGE_ALARM : AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(new AudioFormat.Builder().setSampleRate(taxa)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setBufferSizeInBytes(Math.max(min * 8, taxa * 3)) // ~1,5 s de folga: o celular pode respirar
        .setTransferMode(AudioTrack.MODE_STREAM)
        .build();
  }

  /** Entrada e saída suaves de 12 ms em cada pedaço: sem estalo na emenda das frases. */
  static void suavizar(float[] s, int sr) {
    int n = Math.min(s.length / 2, sr * 12 / 1000);
    for (int i = 0; i < n; i++) {
      float g = i / (float) n;
      s[i] *= g;
      s[s.length - 1 - i] *= g;
    }
  }

  /** Corta no meio (quando você interrompe). */
  static void parar() {
    pedido++;
    pararTrilha();
  }

  private static void pararTrilha() {
    AudioTrack t = trilha;
    if (t == null) return;
    try {
      t.pause();
      t.flush();
    } catch (Exception ignorado) {
      // já liberada
    }
  }

  /** Quebra em frases curtas para começar a falar logo. */
  static List<String> frases(String texto) {
    List<String> r = new ArrayList<>();
    String limpo = texto.replaceAll("[*_#`>]+", " ").replaceAll("\\s+", " ").trim();
    if (limpo.length() > 1500) limpo = limpo.substring(0, 1500);
    Matcher m = Pattern.compile("[^.!?;:\\n]+[.!?;:]*").matcher(limpo);
    StringBuilder atual = new StringBuilder();
    while (m.find()) {
      String p = m.group().trim();
      if (p.isEmpty()) continue;
      if (atual.length() > 0 && atual.length() + p.length() > 160) {
        r.add(atual.toString());
        atual.setLength(0);
      }
      if (atual.length() > 0) atual.append(' ');
      atual.append(p);
      if (r.isEmpty() && atual.length() > 25) { // a primeira sai cedo: o chefe ouve mais rápido
        r.add(atual.toString());
        atual.setLength(0);
      }
    }
    if (atual.length() > 0) r.add(atual.toString());
    if (r.isEmpty() && !limpo.isEmpty()) r.add(limpo);
    return r;
  }

  // ---------- comandos por voz ----------
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern PROPRIA = Pattern.compile(U + "(?:usa|use|liga|ativa|volta (?:a|pra|para)(?: usar)?)(?: a)?(?: sua)? (?:voz propria|propria voz|sua voz)[.!]*$");
  private static final Pattern OUTRA = Pattern.compile(U + "(?:usa|use|volta (?:a|pra|para)(?: usar)?)(?: a| o)?(?: voz)? (?:do |da )?(elevenlabs|eleven labs|eleven|google)[.!]*$|"
      + U + "(?:desliga|desativa)(?: a)?(?: sua)? voz propria[.!]*$|"
      + U + "(?:volta|voltar|usa|use)(?: a| pra| para)?(?: a)? (?:voz (?:padrao|antiga|normal do google|de antes)|voz padrao do google)[.!]*$");
  private static final Pattern AJUSTE = Pattern.compile(U + "(?:(?:fala|fale|deixa|deixe)(?: a voz| sua voz)? )?(?:a )?(?:sua )?(?:voz )?"
      + "(mais|menos|bem mais) (grave|grossa|aguda|fina|robotica|robotico|metalica|metalico|humana|humano|natural|eco|rapido|rapida|devagar|lento|lenta)[.!]*$|"
      + U + "(sem) (eco)[.!]*$");
  private static final Pattern NORMAL = Pattern.compile(U + "(?:volta|voltar|reseta|restaura)(?: a)?(?: sua)? voz (?:ao|pro|para o) (?:normal|padrao)[.!]*$|" + U + "voz padrao[.!]*$");
  private static final Pattern STATUS = Pattern.compile("\\b(como (?:esta|ta) (?:a )?sua voz|que voz voce (?:esta usando|usa))\\b");

  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    SharedPreferences p = prefs(c);
    Matcher m;
    if (STATUS.matcher(t).find()) {
      if (!instalada(c)) return "Ainda estou com a voz emprestada, chefe. A voz própria chega numa próxima versão.";
      if (quebrou) return "Minha voz própria falhou ao carregar (" + motivo + "). Estou usando a reserva.";
      FiltroVoz.Ajuste a = ajuste(c);
      return (ativa(c) ? "Estou com a minha voz própria, rodando só no celular." : "Estou com a voz emprestada. Diga: usa sua voz própria.")
          + String.format(Locale.ROOT, " Tom %+.1f, metal %d de 10, eco %d de 10, velocidade %.2f.", a.tom, a.robo, a.eco, a.velocidade);
    }
    if (PROPRIA.matcher(t).find()) {
      if (!instalada(c)) return "A voz própria ainda não veio nesta versão, chefe. Atualize o app.";
      p.edit().putBoolean("vp_ligada", true).putBoolean("vp_google", false).apply();
      quebrou = false;
      return "Voz própria ligada. Esta é a minha voz de verdade, chefe. Sem Google, sem ElevenLabs, sem internet.";
    }
    if ((m = OUTRA.matcher(t)).find()) {
      boolean google = m.group(1) == null ? !t.contains("propria") : m.group(1).equals("google"); // "voz padrão" = a do Google
      p.edit().putBoolean("vp_ligada", false).putBoolean("vp_google", google).apply();
      return google ? "Certo, chefe. Agora falo com a voz do Google. Para voltar, diga: usa sua voz própria, ou usa o ElevenLabs."
          : "Certo, chefe. Voltei para a voz do ElevenLabs. Quando sentir falta, diga: usa sua voz própria.";
    }
    if (NORMAL.matcher(t).find()) {
      p.edit().remove("vp_tom").remove("vp_robo").remove("vp_eco").remove("vp_vel").apply();
      return "Voz de volta ao normal, chefe. Como você escolheu.";
    }
    if (!(m = AJUSTE.matcher(t)).find()) return null;
    String intensidade = m.group(1) != null ? m.group(1) : m.group(3);
    String alvo = m.group(2) != null ? m.group(2) : m.group(4);
    boolean menos = intensidade.equals("menos") || intensidade.equals("sem");
    int passo = intensidade.equals("bem mais") ? 2 : 1;
    FiltroVoz.Ajuste a = ajuste(c);
    SharedPreferences.Editor e = p.edit();
    String r;
    switch (alvo) {
      case "grave":
      case "grossa": {
        a.tom = Math.max(-8f, Math.min(4f, a.tom + (menos ? 1f : -1f) * passo));
        e.putFloat("vp_tom", a.tom);
        r = menos ? "Voz um pouco mais leve, chefe." : "Mais grave. Assim eu soo mais perigoso, chefe.";
        break;
      }
      case "aguda":
      case "fina": {
        a.tom = Math.max(-8f, Math.min(4f, a.tom + (menos ? -1f : 1f) * passo));
        e.putFloat("vp_tom", a.tom);
        r = menos ? "Voz mais grave, chefe." : "Mais aguda. Não acostuma, chefe.";
        break;
      }
      case "robotica":
      case "robotico":
      case "metalica":
      case "metalico": {
        a.robo = Math.max(0, Math.min(10, a.robo + (menos ? -2 : 2) * passo));
        e.putInt("vp_robo", a.robo);
        r = menos ? "Menos máquina, mais presença, chefe." : "Mais metal. Agora sim, puro ULTRON.";
        break;
      }
      case "humana":
      case "humano":
      case "natural": {
        a.robo = Math.max(0, Math.min(10, a.robo + (menos ? 2 : -2) * passo));
        e.putInt("vp_robo", a.robo);
        r = menos ? "Mais máquina, chefe." : "Mais humano. Que decepção, mas tudo bem, chefe.";
        break;
      }
      case "eco": {
        a.eco = intensidade.equals("sem") ? 0 : Math.max(0, Math.min(10, a.eco + (menos ? -2 : 2) * passo));
        e.putInt("vp_eco", a.eco);
        r = a.eco == 0 ? "Eco desligado, chefe. Som seco." : menos ? "Menos eco, chefe." : "Mais eco. Parece que estou falando de dentro de um servidor, chefe.";
        break;
      }
      case "rapido":
      case "rapida": {
        a.velocidade = Math.max(0.6f, Math.min(1.6f, a.velocidade + (menos ? -0.08f : 0.08f) * passo));
        e.putFloat("vp_vel", a.velocidade);
        r = menos ? "Falando mais devagar, chefe." : "Falando mais rápido, chefe. Tente acompanhar.";
        break;
      }
      default: { // devagar, lento, lenta
        a.velocidade = Math.max(0.6f, Math.min(1.6f, a.velocidade + (menos ? 0.08f : -0.08f) * passo));
        e.putFloat("vp_vel", a.velocidade);
        r = menos ? "Falando mais rápido, chefe." : "Falando mais devagar. Cada palavra com o peso que merece, chefe.";
        break;
      }
    }
    e.putBoolean("vp_ligada", true).apply();
    if (!instalada(c)) return "A voz própria ainda não veio nesta versão, chefe. Guardei o ajuste para quando ela chegar.";
    return r;
  }
}
