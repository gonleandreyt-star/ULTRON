package com.ultron.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.AssetManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.VibrationEffect;
import android.os.Vibrator;

import org.json.JSONArray;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.SpeakerModel;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.regex.Pattern;

// SÓ OBEDECE A VOZ DO DONO: quando alguém diz "Ultron", o modo escuta compara a voz com a do chefe (impressão de
// voz offline, modelo de locutor do Vosk) e só acorda se for ele. Treino: "aprende minha voz" e dizer o nome 6 vezes.
// Comandos: "só obedece minha voz", "qualquer um pode te chamar", "esquece minha voz", "como está a voz do dono".
public class VozDono {
  private static final int AMOSTRAS = 6;
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern TREINAR = Pattern.compile(U
      + "(aprende|aprenda|treina|treine|grava|grave|reconhece|reconheca|cadastra|cadastre) (a )?(minha voz|voz do dono)"
      + "( de novo| outra vez| novamente)?[.!]*$");
  private static final Pattern LIGAR = Pattern.compile(U
      + "((so|somente|apenas) (obedece|obedeca|escuta|escute|atende|atenda) (a )?minha voz"
      + "|(liga|ligue|ativa|ative) (a )?(voz do dono|trava de voz|protecao de voz))[.!]*$");
  private static final Pattern DESLIGAR = Pattern.compile(U
      + "(qualquer (um|pessoa) pode (te )?chamar|obedece qualquer (voz|um|pessoa)"
      + "|(desliga|desligue|desativa|desative) (a )?(voz do dono|trava de voz|protecao de voz))[.!]*$");
  private static final Pattern ESQUECER = Pattern.compile(U + "(esquece|esqueca|apaga|apague) (a )?minha voz[.!]*$");
  private static final Pattern SENSIBILIDADE = Pattern.compile(U + "(?:deixa |deixe )?(?:a )?(?:trava (?:de|da) voz|exigencia|protecao de voz)"
      + " (?:mais |menos )?(leve|fraca|facil|rigorosa|forte|dificil|exigente)[.!]*$|" + U
      + "(?:muda |mude |coloca |coloque |poe )?(?:a )?exigencia (?:para |pra |de |em )?(\\d{2})(?: por cento|%)?[.!]*$");
  private static final Pattern STATUS = Pattern.compile(
      "\\b(como (esta|ta) a (voz do dono|trava de voz)|voce (reconhece|conhece) minha voz)\\b");

  private static final long TREINO_MAX = 3 * 60 * 1000L; // treino esquecido não trava o modo escuta
  private static final int NOTIF = 4444;
  private static SpeakerModel locutor;
  private static boolean tentou = false;
  private static String erroModelo = "";

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static boolean ligada(Context c) {
    return prefs(c).getBoolean("voz_dono", false) && !prefs(c).getString("voz_centro", "").isEmpty();
  }

  private static int treino(Context c) {
    int t = prefs(c).getInt("voz_treino", 0);
    if (t > 0 && System.currentTimeMillis() - prefs(c).getLong("voz_treino_desde", 0) > TREINO_MAX) {
      prefs(c).edit().putInt("voz_treino", 0).remove("voz_amostras").putString("voz_debug", "o treino passou do tempo").apply();
      notificarTreino(c, -1);
      return 0;
    }
    return t;
  }

  private static void debug(Context c, String o) {
    prefs(c).edit().putString("voz_debug", o).apply();
  }

  // ---------- usado pelo modo escuta (Escuta.java, via transformar.py) ----------
  /** Cria o reconhecedor da palavra "Ultron", com a impressão de voz quando a trava estiver ligada. */
  static Recognizer reconhecedor(Context c, Model modelo, String gramatica) throws Exception {
    Recognizer r = new Recognizer(modelo, 16000.0f, gramatica);
    if (ligada(c) || treino(c) > 0) {
      SpeakerModel m = modelo(c);
      if (m != null) r.setSpeakerModel(m);
    }
    return r;
  }

  private static synchronized SpeakerModel modelo(Context c) {
    if (locutor != null || tentou) return locutor;
    tentou = true;
    try {
      File pasta = new File(c.getFilesDir(), "modelo-spk");
      File pronto = new File(pasta, ".pronto");
      if (!pronto.exists()) {
        copiar(c.getAssets(), "modelo-spk", pasta);
        pronto.createNewFile();
      }
      locutor = new SpeakerModel(pasta.getAbsolutePath());
    } catch (Throwable e) {
      locutor = null;
      erroModelo = String.valueOf(e.getMessage());
      tentou = false; // tenta de novo na próxima vez
    }
    return locutor;
  }

  /** O modo escuta ouviu o nome: decide se pode acordar. */
  private static void vibrar(Context c) {
    try {
      android.os.Vibrator vb = (android.os.Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
      if (vb != null) vb.vibrate(android.os.VibrationEffect.createOneShot(60, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
    } catch (Exception ignorado) {
      // sem vibração
    }
  }

  static boolean permite(Context c, String json) {
    boolean treinando = treino(c) > 0;
    if (!ligada(c) && !treinando) return true;
    if (modelo(c) == null) { // sem o modelo de voz: não dá para travar
      debug(c, "o modelo de voz não carregou (" + erroModelo + ")");
      return !treinando;
    }
    float[] v;
    try {
      JSONObject o = new JSONObject(json);
      JSONArray a = o.optJSONArray("spk");
      if (a == null) { // resultado parcial: espera o final, que traz a voz
        if (!o.has("text")) {
          debug(c, "ouvi o nome, esperando o fim da palavra");
          return false;
        }
        // final sem impressão de voz: acontece quando a palavra é curta demais para medir.
        // Não dá para ter certeza; se você chamar de novo em até 25 s, eu aceito.
        if (treinando) return false;
        long agora = System.currentTimeMillis();
        long quase = prefs(c).getLong("voz_quase", 0);
        if (quase > 0 && agora - quase < 25000) {
          prefs(c).edit().putLong("voz_quase", 0).apply();
          debug(c, "ouvi o nome sem dar para medir a voz, mas você insistiu: aceitei");
          return true;
        }
        prefs(c).edit().putLong("voz_quase", agora).apply();
        vibrar(c);
        debug(c, "ouvi o nome, mas curto demais para medir sua voz: chame de novo, ou fale Ultron e o pedido juntos");
        return false;
      }
      v = new float[a.length()];
      for (int i = 0; i < v.length; i++) v[i] = (float) a.getDouble(i);
    } catch (Exception e) {
      return false;
    }
    if (treinando) {
      if (System.currentTimeMillis() < prefs(c).getLong("voz_treino_inicio", 0)) {
        debug(c, "ouvi o nome antes de eu terminar de falar");
        return false;
      }
      guardarAmostra(c, v);
      return false;
    }
    float[] centro = ler(prefs(c).getString("voz_centro", ""));
    if (centro == null || centro.length != v.length) return true;
    double nota = cosseno(v, centro);
    double limite = prefs(c).getFloat("voz_limite", 0.5f);
    prefs(c).edit().putFloat("voz_ultima", (float) nota).apply();
    if (nota >= limite) {
      // reconheceu: ajusta devagar ao jeito do chefe falar (gripe, cansaço, outro ambiente, distância)
      float peso = nota >= limite + 0.1 ? 0.05f : 0.03f;
      for (int i = 0; i < centro.length; i++) centro[i] = (1 - peso) * centro[i] + peso * v[i];
      prefs(c).edit().putString("voz_centro", texto(centro)).putLong("voz_quase", 0).apply();
      return true;
    }
    // INSISTÊNCIA: se você chamou, bateu perto do limite e chamou de novo em até 25 s, é você mesmo tentando.
    // Ele aceita, aprende essa versão da sua voz e afrouxa um pouquinho a exigência (nunca abaixo de 35%).
    long agora = System.currentTimeMillis();
    boolean perto = nota >= limite - 0.15;
    long quase = prefs(c).getLong("voz_quase", 0);
    if (perto && quase > 0 && agora - quase < 25000) {
      for (int i = 0; i < centro.length; i++) centro[i] = 0.85f * centro[i] + 0.15f * v[i];
      float novo = (float) Math.max(0.35, Math.min(limite, nota) - 0.02);
      prefs(c).edit().putString("voz_centro", texto(centro)).putFloat("voz_limite", novo).putLong("voz_quase", 0).apply();
      debug(c, String.format(java.util.Locale.ROOT, "você insistiu (%d%%): aceitei e aprendi sua voz assim; exigência agora %d%%",
          Math.round(nota * 100), Math.round(novo * 100)));
      return true;
    }
    if (perto) {
      prefs(c).edit().putLong("voz_quase", agora).apply();
      vibrar(c); // "ouvi, mas não tive certeza que é você; chama de novo"
      debug(c, String.format(java.util.Locale.ROOT, "quase te reconheci (%d%% de %d%%): chame de novo que eu aceito",
          Math.round(nota * 100), Math.round(limite * 100)));
    }
    return false;
  }

  private static void guardarAmostra(Context c, float[] v) {
    SharedPreferences p = prefs(c);
    String amostras = p.getString("voz_amostras", "");
    amostras = amostras.isEmpty() ? texto(v) : amostras + ";" + texto(v);
    int falta = treino(c) - 1;
    p.edit().putString("voz_amostras", amostras).putInt("voz_treino", falta)
        .putString("voz_debug", "amostra " + (AMOSTRAS - falta) + " gravada").apply();
    apito(c, falta == 0 ? ToneGenerator.TONE_PROP_ACK : ToneGenerator.TONE_PROP_BEEP);
    notificarTreino(c, AMOSTRAS - falta);
    if (falta > 0) return;
    notificarTreino(c, -1);
    // terminou: o centro é a média; a margem sai de quão parecidas as amostras são entre si
    String[] partes = amostras.split(";");
    float[] centro = null;
    for (String s : partes) {
      float[] x = ler(s);
      if (x == null) continue;
      if (centro == null) centro = new float[x.length];
      if (x.length != centro.length) continue;
      for (int i = 0; i < x.length; i++) centro[i] += x[i] / partes.length;
    }
    if (centro == null) {
      Proativo.dizer(c, "Não consegui gravar sua voz, chefe. Tente de novo.", () -> { });
      return;
    }
    double pior = 1;
    for (String s : partes) {
      float[] x = ler(s);
      if (x != null && x.length == centro.length) pior = Math.min(pior, cosseno(x, centro));
    }
    // folga maior: no dia a dia você chama de longe, com barulho, e a voz bate menos que no treino
    float limite = (float) Math.max(0.3, Math.min(0.75, pior - 0.18));
    p.edit().putString("voz_centro", texto(centro)).putFloat("voz_limite", limite).putBoolean("voz_dono", true)
        .remove("voz_amostras").apply();
    Proativo.dizer(c, "Pronto, chefe. Agora eu só acordo com a sua voz. Os outros podem gritar à vontade.", () -> { });
  }

  // ---------- comandos ----------
  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    if (STATUS.matcher(t).find()) {
      int falta = treino(c);
      String ultimo = prefs(c).getString("voz_debug", "nada ainda");
      if (falta > 0) return "Estou gravando sua voz, chefe: " + (AMOSTRAS - falta) + " de " + AMOSTRAS + " amostras. "
          + "O modo escuta está " + (Escuta.ligada(c) ? "ligado" : "DESLIGADO") + ". Último sinal: " + ultimo + ".";
      if (!ligada(c)) return "A trava de voz está desligada: qualquer um pode me chamar, chefe. Diga: aprende minha voz.";
      return String.format(Locale.ROOT, "Só obedeço a sua voz, chefe. Exigência de %d%%; a última voz que me chamou "
          + "bateu %d%%. Último sinal: %s.", Math.round(prefs(c).getFloat("voz_limite", 0.5f) * 100),
          Math.round(prefs(c).getFloat("voz_ultima", 0f) * 100), prefs(c).getString("voz_debug", "nada"));
    }
    java.util.regex.Matcher ms = SENSIBILIDADE.matcher(t);
    if (ms.find()) {
      float atual = prefs(c).getFloat("voz_limite", 0.5f);
      float novo;
      if (ms.group(2) != null) novo = Integer.parseInt(ms.group(2)) / 100f;
      else {
        boolean leve = ms.group(1).matches("leve|fraca|facil") ^ t.contains("menos ");
        novo = atual + (leve ? -0.07f : 0.07f);
      }
      novo = Math.max(0.3f, Math.min(0.85f, novo));
      prefs(c).edit().putFloat("voz_limite", novo).apply();
      return String.format(Locale.ROOT, "Exigência da trava de voz agora em %d%%, chefe. A última voz que me chamou bateu %d%%. %s",
          Math.round(novo * 100), Math.round(prefs(c).getFloat("voz_ultima", 0f) * 100),
          novo <= 0.4f ? "Mais leve que isso, qualquer um me chama." : "");
    }
    if (ESQUECER.matcher(t).find()) {
      prefs(c).edit().remove("voz_centro").remove("voz_amostras").putBoolean("voz_dono", false).putInt("voz_treino", 0).apply();
      reiniciarEscuta(c);
      return "Esqueci a sua voz, chefe. Qualquer um pode me chamar de novo.";
    }
    if (DESLIGAR.matcher(t).find()) {
      prefs(c).edit().putBoolean("voz_dono", false).apply();
      reiniciarEscuta(c);
      return "Trava de voz desligada. Qualquer um pode me chamar, chefe.";
    }
    boolean ligar = LIGAR.matcher(t).find();
    boolean treinar = TREINAR.matcher(t).find();
    if (!ligar && !treinar) return null;
    if (ligar && !treinar && !prefs(c).getString("voz_centro", "").isEmpty()) {
      prefs(c).edit().putBoolean("voz_dono", true).apply();
      reiniciarEscuta(c);
      return "Trava de voz ligada. Só acordo com você, chefe.";
    }
    if (!Escuta.ligada(c)) return "Primeiro ligue o modo escuta, chefe: diga ativa a escuta. Depois peça de novo.";
    long agora = System.currentTimeMillis();
    prefs(c).edit().putInt("voz_treino", AMOSTRAS).remove("voz_amostras").putString("voz_debug", "treino começou")
        .putLong("voz_treino_desde", agora).putLong("voz_treino_inicio", agora + 8000).apply();
    reiniciarEscuta(c);
    notificarTreino(c, 0);
    // a fala não usa o meu nome, para eu não gravar a minha própria voz
    return "Vamos gravar sua voz, chefe. Quando eu parar de falar, diga meu nome " + AMOSTRAS
        + " vezes, com uma pausa entre cada. Eu apito a cada uma.";
  }

  private static void reiniciarEscuta(Context c) {
    if (!Escuta.ligada(c)) return;
    Escuta.pausar(c);
    Escuta.retomar(c);
  }

  // ---------- contas ----------
  private static double cosseno(float[] a, float[] b) {
    double ab = 0, aa = 0, bb = 0;
    for (int i = 0; i < a.length; i++) {
      ab += a[i] * b[i];
      aa += a[i] * a[i];
      bb += b[i] * b[i];
    }
    return aa == 0 || bb == 0 ? 0 : ab / Math.sqrt(aa * bb);
  }

  private static String texto(float[] v) {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < v.length; i++) {
      if (i > 0) sb.append(',');
      sb.append(String.format(Locale.ROOT, "%.5f", v[i]));
    }
    return sb.toString();
  }

  private static float[] ler(String s) {
    if (s == null || s.isEmpty()) return null;
    try {
      String[] p = s.split(",");
      float[] v = new float[p.length];
      for (int i = 0; i < p.length; i++) v[i] = Float.parseFloat(p[i]);
      return v;
    } catch (Exception e) {
      return null;
    }
  }

  /** Notificação com a contagem: "Voz do dono: 2 de 6". -1 tira. */
  private static void notificarTreino(Context c, int feitas) {
    try {
      NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
      if (nm == null) return;
      if (feitas < 0) {
        nm.cancel(NOTIF);
        return;
      }
      nm.createNotificationChannel(new NotificationChannel("ultron_voz", "ULTRON voz do dono", NotificationManager.IMPORTANCE_LOW));
      nm.notify(NOTIF, new Notification.Builder(c, "ultron_voz")
          .setContentTitle("Gravando sua voz: " + feitas + " de " + AMOSTRAS)
          .setContentText("Diga o nome do ULTRON, com uma pausa entre cada vez.")
          .setSmallIcon(android.R.drawable.ic_btn_speak_now)
          .setProgress(AMOSTRAS, feitas, false)
          .setOngoing(true)
          .build());
    } catch (Exception ignorado) {
      // sem notificação
    }
  }

  /** Apito no volume de mídia (toca até no silencioso) e uma vibrada curta. */
  private static void apito(Context c, int tom) {
    try {
      Vibrator v = (Vibrator) c.getSystemService(Context.VIBRATOR_SERVICE);
      if (v != null) v.vibrate(VibrationEffect.createOneShot(tom == ToneGenerator.TONE_PROP_ACK ? 400 : 120,
          VibrationEffect.DEFAULT_AMPLITUDE));
    } catch (Exception ignorado) {
      // sem vibração
    }
    try {
      ToneGenerator g = new ToneGenerator(AudioManager.STREAM_MUSIC, 90);
      g.startTone(tom, 180);
      new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(g::release, 400);
    } catch (Exception ignorado) {
      // sem som
    }
  }

  private static void copiar(AssetManager am, String caminho, File destino) throws Exception {
    String[] itens = am.list(caminho);
    if (itens == null || itens.length == 0) {
      destino.getParentFile().mkdirs();
      try (InputStream is = am.open(caminho); OutputStream os = new FileOutputStream(destino)) {
        byte[] b = new byte[16384];
        int n;
        while ((n = is.read(b)) > 0) os.write(b, 0, n);
      }
      return;
    }
    destino.mkdirs();
    for (String item : itens) copiar(am, caminho + "/" + item, new File(destino, item));
  }
}
