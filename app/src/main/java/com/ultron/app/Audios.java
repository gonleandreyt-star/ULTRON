package com.ultron.app;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import java.io.File;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

// Áudios: o ULTRON acha, toca e OUVE (transcreve com o Gemini) áudios do WhatsApp, Telegram, gravações,
// músicas e downloads. Para saber de quem é cada áudio do WhatsApp, ele anota a hora em que chegou
// a notificação "Mensagem de voz" de cada pessoa e procura o arquivo salvo naquele momento.
public class Audios {
  private static final String[] EXT = {".opus", ".ogg", ".m4a", ".mp3", ".aac", ".wav", ".amr", ".3gp", ".flac"};
  private static final Pattern VOZ = Pattern.compile("(mensagem de voz|mensagem de audio|\\baudio\\b|voice message|🎤)");
  private static final long JANELA = 3 * 60_000L; // áudio salvo até 3 min da notificação = é daquela pessoa
  private static final List<File> ultimaLista = new ArrayList<>();
  private static MediaPlayer player;
  private static File tocando;
  private static float velocidade = 1f;

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("ultron_audios", Context.MODE_PRIVATE);
  }

  // ---------- anotar quem mandou áudio (chamado pelo AvisoService) ----------
  static synchronized void notar(Context c, String pacote, String quem, String texto, long quando) {
    if (!pacote.startsWith("com.whatsapp") && !pacote.startsWith("org.telegram")) return;
    if (!VOZ.matcher(Abridor.normalizar(texto)).find() && !texto.contains("🎤")) return;
    String nome = quem.replaceAll("\\s*\\(\\d+ mensage\\w*\\)", "").replace('\t', ' ').trim();
    List<String> linhas = new ArrayList<>();
    String s = prefs(c).getString("chegadas", "");
    if (!s.isEmpty()) for (String l : s.split("\n")) linhas.add(l);
    String nova = quando + "\t" + nome;
    // o WhatsApp atualiza a mesma notificação várias vezes: evita repetir
    if (!linhas.isEmpty()) {
      String[] u = linhas.get(linhas.size() - 1).split("\t", 2);
      if (u.length == 2 && u[1].equals(nome) && quando - Long.parseLong(u[0]) < 5000) return;
    }
    linhas.add(nova);
    while (linhas.size() > 80) linhas.remove(0);
    prefs(c).edit().putString("chegadas", String.join("\n", linhas)).apply();
  }

  /** Momentos (mais recentes primeiro) em que alguém com esse nome mandou áudio. */
  private static List<long[]> momentos(Context c, String de) {
    String alvo = Controle.chave(de);
    List<long[]> m = new ArrayList<>();
    String s = prefs(c).getString("chegadas", "");
    if (s.isEmpty()) return m;
    String[] ls = s.split("\n");
    for (int i = ls.length - 1; i >= 0; i--) {
      String[] p = ls[i].split("\t", 2);
      if (p.length == 2 && (alvo.isEmpty() || Controle.chave(p[1]).contains(alvo))) m.add(new long[]{Long.parseLong(p[0])});
    }
    return m;
  }

  private static String deQuem(Context c, File f) {
    String s = prefs(c).getString("chegadas", "");
    if (s.isEmpty()) return null;
    String melhor = null;
    long dif = JANELA;
    for (String l : s.split("\n")) {
      String[] p = l.split("\t", 2);
      if (p.length < 2) continue;
      long d = Math.abs(f.lastModified() - Long.parseLong(p[0]));
      if (d < dif) {
        dif = d;
        melhor = p[1];
      }
    }
    return melhor;
  }

  // ---------- a ferramenta ----------
  static String executar(Context c, String chave, String acao, String de, String origem, String busca, int numero, double vel) {
    String a = Controle.chave(acao);
    try {
      if (a.startsWith("paus")) return pausar();
      if (a.startsWith("contin") || a.startsWith("retom")) return continuar();
      if (a.startsWith("par") || a.startsWith("stop")) return parar() ? "Áudio parado." : "Nenhum áudio tocando.";
      if (a.startsWith("veloc")) return mudarVelocidade(vel);

      String falta = semPermissao(c);
      if (falta != null) return falta;
      if (a.startsWith("list")) return listar(c, Controle.chave(origem));

      File f = escolher(c, de, Controle.chave(origem), busca, numero);
      if (f == null) {
        return "Não achei esse áudio nos arquivos. Se for do WhatsApp, abra a conversa com agir_na_tela e toque no "
            + "botão de reproduzir do áudio (ou use listar para ver os áudios recentes).";
      }
      String quem = deQuem(c, f);
      String sobre = descrever(f) + (quem != null ? ", de " + quem : "");
      if (a.startsWith("transcr") || a.startsWith("ouv") || a.startsWith("resum") || a.startsWith("entend")) {
        return "Áudio (" + sobre + "):\n" + transcrever(chave, f);
      }
      if (vel > 0) velocidade = (float) Math.max(0.5, Math.min(3, vel));
      tocar(f);
      return "Vai começar a tocar em 2 segundos: " + sobre + ". Responda só uma frase bem curta.";
    } catch (Exception e) {
      return "Erro com o áudio: " + e.getMessage();
    }
  }

  // ---------- achar os arquivos ----------
  private static String semPermissao(Context c) {
    if (Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()) return null;
    try {
      Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + c.getPackageName()));
      i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      c.startActivity(i);
    } catch (Exception e) {
      try {
        Intent i = new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
      } catch (Exception ignorado) {
        // sem tela
      }
    }
    return "Preciso do 'Acesso a todos os arquivos' para achar os áudios. Abri a tela: o chefe ativa para o ULTRON e pede de novo.";
  }

  private static List<File> pastas(String origem) {
    File r = Environment.getExternalStorageDirectory();
    List<File> p = new ArrayList<>();
    boolean todas = origem.isEmpty() || origem.contains("qualquer") || origem.contains("tud");
    if (todas || origem.contains("whats") || origem.contains("zap")) {
      String[] w = {"Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes",
          "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Audio",
          "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Voice Notes",
          "Android/media/com.whatsapp.w4b/WhatsApp Business/Media/WhatsApp Business Audio",
          "WhatsApp/Media/WhatsApp Voice Notes", "WhatsApp/Media/WhatsApp Audio"};
      for (String x : w) p.add(new File(r, x));
    }
    if (todas || origem.contains("telegram")) {
      p.add(new File(r, "Telegram/Telegram Audio"));
      p.add(new File(r, "Download/Telegram"));
    }
    if (todas || origem.contains("grava")) {
      p.add(new File(r, "Recordings"));
      p.add(new File(r, "MIUI/sound_recorder"));
      p.add(new File(r, "Music/Recordings"));
    }
    if (todas || origem.contains("music")) p.add(new File(r, "Music"));
    if (todas || origem.contains("download")) p.add(new File(r, "Download"));
    return p;
  }

  private static List<File> audios(String origem) {
    List<File> todos = new ArrayList<>();
    for (File d : pastas(origem)) varrer(d, todos, 0);
    todos.sort((x, y) -> Long.compare(y.lastModified(), x.lastModified()));
    return todos;
  }

  private static void varrer(File d, List<File> saida, int prof) {
    if (d == null || !d.isDirectory() || prof > 3 || saida.size() > 3000) return;
    if (d.getName().equalsIgnoreCase("Sent") || d.getName().startsWith(".")) return; // pula os que o chefe enviou
    File[] fs = d.listFiles();
    if (fs == null) return;
    for (File f : fs) {
      if (f.isDirectory()) varrer(f, saida, prof + 1);
      else if (f.length() > 0 && ehAudio(f.getName())) saida.add(f);
    }
  }

  private static boolean ehAudio(String nome) {
    String n = nome.toLowerCase(Locale.ROOT);
    for (String e : EXT) if (n.endsWith(e)) return true;
    return false;
  }

  private static File escolher(Context c, String de, String origem, String busca, int numero) {
    if (numero >= 0) {
      synchronized (ultimaLista) {
        if (numero < ultimaLista.size()) return ultimaLista.get(numero);
      }
    }
    List<File> todos = audios(origem);
    if (!busca.trim().isEmpty()) {
      String b = Controle.chave(busca);
      List<File> f = new ArrayList<>();
      for (File x : todos) if (Controle.chave(x.getName()).contains(b)) f.add(x);
      todos = f;
    }
    if (todos.isEmpty()) return null;
    String d = Controle.chave(de);
    if (d.isEmpty() || d.matches("(o )?(ultim\\w*|qualquer|mais recente)")) return todos.get(0);
    // de uma pessoa: o arquivo salvo mais perto da hora em que chegou o áudio dela
    for (long[] m : momentos(c, de)) {
      File melhor = null;
      long dif = JANELA;
      for (File f : todos) {
        long x = Math.abs(f.lastModified() - m[0]);
        if (x < dif) {
          dif = x;
          melhor = f;
        }
      }
      if (melhor != null) return melhor;
    }
    return null;
  }

  private static String listar(Context c, String origem) {
    List<File> todos = audios(origem);
    if (todos.isEmpty()) return "Nenhum áudio encontrado.";
    StringBuilder sb = new StringBuilder();
    synchronized (ultimaLista) {
      ultimaLista.clear();
      for (int i = 0; i < todos.size() && i < 12; i++) {
        File f = todos.get(i);
        ultimaLista.add(f);
        String quem = deQuem(c, f);
        sb.append('[').append(i).append("] ").append(descrever(f));
        if (quem != null) sb.append(", de ").append(quem);
        sb.append('\n');
      }
    }
    return sb + "(para tocar ou ouvir um deles, use numero)";
  }

  private static String descrever(File f) {
    String onde = f.getPath().contains("WhatsApp") ? "WhatsApp" : f.getPath().contains("Telegram") ? "Telegram"
        : f.getPath().toLowerCase(Locale.ROOT).contains("record") ? "gravação" : f.getPath().contains("Music") ? "música"
        : "arquivo";
    String quando = new SimpleDateFormat("dd/MM HH:mm", new Locale("pt", "BR")).format(new Date(f.lastModified()));
    String dur = "";
    MediaMetadataRetriever r = new MediaMetadataRetriever();
    try {
      r.setDataSource(f.getAbsolutePath());
      String ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
      if (ms != null) {
        long s = Long.parseLong(ms) / 1000;
        dur = ", " + (s >= 60 ? s / 60 + " min " + s % 60 + " s" : s + " s");
      }
    } catch (Exception ignorado) {
      // sem duração
    } finally {
      try {
        r.release();
      } catch (Exception ignorado) {
        // nada
      }
    }
    String nome = onde.equals("arquivo") || onde.equals("música") ? " '" + f.getName() + "'" : "";
    return onde + nome + " de " + quando + dur;
  }

  // ---------- ouvir: transcrição pelo Gemini ----------
  private static String transcrever(String chave, File f) throws Exception {
    if (f.length() > 14L * 1024 * 1024) return "Áudio grande demais para transcrever (máximo uns 14 MB).";
    String n = f.getName().toLowerCase(Locale.ROOT);
    String mime = n.endsWith(".opus") || n.endsWith(".ogg") ? "audio/ogg" : n.endsWith(".mp3") ? "audio/mp3"
        : n.endsWith(".wav") ? "audio/wav" : n.endsWith(".aac") ? "audio/aac" : n.endsWith(".flac") ? "audio/flac"
        : n.endsWith(".m4a") ? "audio/mp4" : null;
    if (mime == null) return "Esse formato de áudio não dá para transcrever; só tocar.";
    byte[] dados = Files.readAllBytes(f.toPath());
    return Agente.ouvir(chave, dados, mime,
        "Transcreva fielmente este áudio, em português do Brasil. Se for em outra língua, transcreva e traduza. "
            + "Se for música, diga qual parece ser e resuma o tema, sem transcrever a letra. "
            + "No fim, numa linha começando com 'Resumo:', resuma em uma frase.");
  }

  // ---------- tocar ----------
  private static void tocar(File f) {
    parar();
    tocando = f;
    new Handler(Looper.getMainLooper()).postDelayed(() -> {
      synchronized (Audios.class) {
        if (tocando != f) return; // outro pedido chegou antes
        try {
          MediaPlayer mp = new MediaPlayer();
          mp.setDataSource(f.getAbsolutePath());
          mp.prepare();
          mp.setOnCompletionListener(x -> {
            synchronized (Audios.class) {
              x.release();
              if (player == x) player = null;
            }
          });
          mp.start();
          if (velocidade != 1f) mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(velocidade));
          player = mp;
        } catch (Exception ignorado) {
          // arquivo inválido
        }
      }
    }, 2000); // tempo do ULTRON terminar de falar
  }

  private static synchronized String pausar() {
    if (player == null || !player.isPlaying()) return "Nenhum áudio tocando.";
    player.pause();
    return "Áudio pausado.";
  }

  private static synchronized String continuar() {
    if (player == null) return "Não há áudio pausado.";
    player.start();
    return "Continuando o áudio.";
  }

  private static synchronized boolean parar() {
    tocando = null;
    if (player == null) return false;
    try {
      player.stop();
    } catch (Exception ignorado) {
      // já parado
    }
    player.release();
    player = null;
    return true;
  }

  private static synchronized String mudarVelocidade(double v) {
    if (v <= 0) return "Diga a velocidade, por exemplo 1.5 ou 2.";
    velocidade = (float) Math.max(0.5, Math.min(3, v));
    if (player != null && player.isPlaying()) player.setPlaybackParams(player.getPlaybackParams().setSpeed(velocidade));
    return "Velocidade " + velocidade + "x.";
  }
}
