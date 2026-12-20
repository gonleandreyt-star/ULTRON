package com.ultron.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// CONVERSA ENTRE OS DOIS (e com você). Os dois apps instalados no mesmo celular conversam entre si, cada um com a
// própria personalidade e a própria voz, passando a vez um para o outro.
// 1) Conversa livre ou debate: "conversa com o Jarvis sobre futebol", "debate com o Ultron se vale a pena comprar um PS5",
//    "conversem sobre a vida". Eles alternam falas (8 no total) e encerram sozinhos. "Para a conversa" encerra antes,
//    e a notificação tem o botão Parar.
// 2) Conversa a três: "liga a conversa a três". A cada coisa que você disser, quem você chamou responde e o outro
//    comenta logo depois. "Desliga a conversa a três".
// Enquanto falam, a escuta pelo nome fica pausada nos dois, para um não acordar o outro.
// REVEZAMENTO (sem atraso e sem falar junto): quem vai falar primeiro manda o TEXTO da própria fala para o outro, que
// já começa a pensar a resposta enquanto ouve; quando termina de falar, manda "pronto" (a vez). O outro só abre a boca
// com a vez na mão E o som do celular em silêncio. Resposta pensada pelo modelo rápido do Gemini.
public class Dialogo {
  private static final String U = "^(?:(?:ultron|jarvis|jarbas)[,\\s]+)?(?:por favor[,\\s]+)?";
  // o parceiro pode ser chamado pelo nome ou por apelido (apelido é melhor: o nome acorda o outro app na hora)
  private static final String OUTRO = "(?:o |a |seu |sua |meu |minha )?(jarvis|jarbas|ultron|colega|mordomo|lata velha|lata de sardinha|lata|"
      + "rival|outro|irmao|parceiro|robo)";
  private static final String VERBO = "(?:conversa|conversar|converse|conversem|bate (?:um )?papo|bater (?:um )?papo|batam (?:um )?papo|"
      + "papeia|papear|debate|debater|debata|debatam|discute|discutir|discuta|discutam|troca (?:uma )?ideia|trocar (?:uma )?ideia|"
      + "fala|falar|fale|dialoga|dialogar)";
  private static final String TEMA = "(?:,? (?:sobre|a respeito de|se|de) (.+?))?[.!?]*$";
  private static final Pattern DEBATE = Pattern.compile("\\b" + VERBO + " (?:um pouco |agora |rapidinho )?com " + OUTRO + "\\b" + TEMA + "|"
      + "\\b(?:voce e (?:o |a )?\\w+|voces dois|voces|os dois) (?:conversem|conversarem|conversar|conversando|debatam|debaterem|debater|"
      + "discutam|discutirem|batam um papo|batendo papo|baterem um papo)" + TEMA + "|"
      + "^(?:(?:ultron|jarvis|jarbas)[,\\s]+)?(?:conversem|debatam|discutam|batam um papo|troquem uma ideia)" + TEMA);
  private static final Pattern PARAR = Pattern.compile(U + "(?:para|pare|parem|encerra|encerre|chega de|termina|terminem) (?:a |o |essa |esse )?"
      + "(?:conversa|debate|papo|discussao)(?: de voces| entre voces| com .+)?[.!]*$");
  private static final Pattern MESA = Pattern.compile(U + "(liga|ligue|ativa|ative|abre|comeca|inicia|desliga|desligue|desativa|desative|fecha|encerra|termina)"
      + "(?: a| o)? (?:mesa redonda|conversa a tres|conversa em tres|conversa em trio|modo trio)[.!]*$");
  // na conversa a três, ordens ao celular continuam sendo ordens (não viram papo)
  private static final Pattern ORDEM = Pattern.compile("^(?:(?:ultron|jarvis)[,\\s]+)?(?:abre|abra|liga|ligue|desliga|desligue|toca|toque|manda|mande|envia|"
      + "envie|coloca|coloque|poe|aumenta|abaixa|diminui|para|pare|pausa|tira|tire|marca|cria|crie|agenda|lembra|me lembra|bloqueia|"
      + "desbloqueia|ativa|ative|desativa|desative|responde|responda|apaga|limpa|atualiza|chama|grava|tira foto)\\b");
  private static final String SEGREDO = "stark-dialogo-7f3a91"; // só os dois apps conhecem
  private static final int FALAS = 8;
  private static final Handler UI = new Handler(Looper.getMainLooper());
  private static volatile boolean parado = false;
  static volatile boolean interno = false; // comando vindo do cérebro/mente (não é o usuário falando)

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  // nomes escritos em pedaços de propósito: a troca de nomes que gera o outro app não pode mexer neles
  static boolean souUltron(Context c) {
    return c.getPackageName().startsWith("com.ul" + "tron");
  }

  static String meuNome(Context c) {
    return souUltron(c) ? "UL" + "TRON" : "JAR" + "VIS";
  }

  static String nomeDoOutro(Context c) {
    return souUltron(c) ? "JAR" + "VIS" : "UL" + "TRON";
  }

  private static String pacoteDoOutro(Context c) {
    return souUltron(c) ? "com.jar" + "vis.stark" : "com.ul" + "tron.app";
  }

  private static boolean outroInstalado(Context c) {
    try {
      c.getPackageManager().getPackageInfo(pacoteDoOutro(c), 0);
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  // ---------- comandos ----------
  static String comando(Context c, String fala) {
    String orig = fala.trim();
    String t = Abridor.normalizar(orig);
    if (PARAR.matcher(t).find()) {
      boolean tinha = prefs(c).getBoolean("dialogo_ativo", false);
      encerrar(c, true);
      return tinha ? "Conversa encerrada." : null;
    }
    Matcher m = MESA.matcher(t);
    if (m.find()) {
      boolean ligar = !m.group(1).matches("desliga|desligue|desativa|desative|fecha|encerra|termina");
      if (ligar && !outroInstalado(c)) return "O " + capital(nomeDoOutro(c)) + " não está instalado neste celular.";
      prefs(c).edit().putBoolean("mesa", ligar).putLong("mesa_quando", System.currentTimeMillis())
          .putString("dialogo_hist", "[]").apply();
      return ligar ? "Conversa a três ligada. Fale comigo normalmente; eu respondo e o " + capital(nomeDoOutro(c))
          + " comenta em seguida. Para encerrar: desliga a conversa a três."
          : "Conversa a três desligada.";
    }
    m = DEBATE.matcher(t);
    if (m.find()) {
      // "conversa com o Jarvis" ouvido pelo próprio Jarvis (o nome dele o acordou): quem começa é o outro, eu fico quieto
      String alvo = m.group(1) == null ? "" : m.group(1);
      if (alvo.matches(souUltron(c) ? "ul" + "tron" : "jar" + "vis|jarbas")) return "";
      String tema = m.group(2) != null ? m.group(2) : m.group(3) != null ? m.group(3) : m.group(4);
      tema = tema == null ? "" : original(orig, tema);
      if (!outroInstalado(c)) return "O " + capital(nomeDoOutro(c)) + " não está instalado neste celular. Instale os dois para eles conversarem.";
      String chave = prefs(c).getString("chave", "");
      if (chave.isEmpty()) return "Preciso da chave do Gemini para conversar.";
      final String assunto = tema;
      String abertura = Ambiente.foraDaTela(() -> gerar(c, chave, new JSONArray(), assunto, "abrir"), 25000);
      if (abertura == null) return "Não consegui puxar assunto agora. Confira a internet.";
      try {
        JSONArray h = new JSONArray().put(new JSONObject().put("q", meuNome(c)).put("f", abertura));
        parado = false;
        prefs(c).edit().putBoolean("dialogo_ativo", true).apply();
        Escuta.pausar(c);
        avisoComParar(c, assunto);
        enviar(c, "texto", h, assunto, FALAS - 1, "debate"); // o outro já pensa a resposta enquanto eu falo
        UI.postDelayed(() -> minhaVez(c, abertura, () -> {
          if (!parado) enviar(c, "pronto", null, assunto, 0, "debate");
        }), 900);
      } catch (Exception e) {
        return "Não consegui chamar o " + capital(nomeDoOutro(c)) + ".";
      }
      return ""; // a fala é minha, por aqui: a tela não repete
    }
    // conversa a três: o que você disser vira papo dos três
    if (prefs(c).getBoolean("mesa", false)) {
      if (System.currentTimeMillis() - prefs(c).getLong("mesa_quando", 0) > 30 * 60000L) { // 30 min parada: encerra
        prefs(c).edit().putBoolean("mesa", false).apply();
        return null;
      }
      if (interno || ORDEM.matcher(t).find() || t.length() < 2) return null;
      String chave = prefs(c).getString("chave", "");
      if (chave.isEmpty()) return null;
      JSONArray h = historico(c);
      try {
        h.put(new JSONObject().put("q", "USUARIO").put("f", orig));
      } catch (Exception ignorado) {
      }
      String resposta = Ambiente.foraDaTela(() -> gerar(c, chave, h, "", "mesa_primeiro"), 25000);
      if (resposta == null) return null;
      try {
        h.put(new JSONObject().put("q", meuNome(c)).put("f", resposta));
        guardar(c, h);
        prefs(c).edit().putLong("mesa_quando", System.currentTimeMillis()).apply();
        // o colega já pensa o comentário enquanto eu falo; só fala depois que eu terminar
        enviar(c, "texto", h, "", 1, "mesa");
        UI.postDelayed(() -> minhaVez(c, resposta, () -> enviar(c, "pronto", null, "", 0, "mesa")), 900);
      } catch (Exception ignorado) {
        return resposta;
      }
      return "";
    }
    return null;
  }

  /** Recupera o tema com acentos, do jeito que foi falado. */
  private static String original(String orig, String normal) {
    int i = Abridor.normalizar(orig).lastIndexOf(normal);
    return i >= 0 && i + normal.length() <= orig.length() ? orig.substring(i, i + normal.length()) : normal;
  }

  private static String capital(String s) {
    return s.isEmpty() ? s : s.charAt(0) + s.substring(1).toLowerCase(Locale.ROOT);
  }

  private static JSONArray historico(Context c) {
    try {
      return new JSONArray(prefs(c).getString("dialogo_hist", "[]"));
    } catch (Exception e) {
      return new JSONArray();
    }
  }

  private static void guardar(Context c, JSONArray h) {
    while (h.length() > 16) h.remove(0);
    prefs(c).edit().putString("dialogo_hist", h.toString()).apply();
  }

  // ---------- a fala de cada um, com a própria personalidade ----------
  private static String gerar(Context c, String chave, JSONArray h, String tema, String momento) throws Exception {
    String eu = capital(meuNome(c)), ele = capital(nomeDoOutro(c));
    int ironia = prefs(c).getInt("ironia", 3);
    StringBuilder conversa = new StringBuilder();
    for (int i = 0; i < h.length(); i++) {
      JSONObject o = h.getJSONObject(i);
      String q = o.optString("q");
      conversa.append(q.equals("USUARIO") ? "O usuário" : capital(q)).append(": ").append(o.optString("f")).append("\n");
    }
    String sistema = Cerebro.PERSONALIDADE + " Nível de ironia: " + ironia + " de 10.\n"
        + "Agora você está numa conversa falada em voz alta com " + ele + ", outra IA que mora no mesmo celular do usuário, "
        + "com personalidade bem diferente da sua (" + (souUltron(c) ? "um mordomo britânico, educado e elegante"
        : "uma IA confiante, irônica e um pouco arrogante") + "). Vocês se conhecem e têm uma rivalidade divertida e amigável. "
        + "REGRAS: fale só a sua próxima fala, em português do Brasil, natural, como gente conversando; no máximo 35 palavras; "
        + "sem emojis, sem listas, sem marcar quem fala. NUNCA escreva o seu nome nem o nome do outro "
        + "(eles acordam os assistentes): chame o outro de 'meu colega', 'o mordomo', 'a lata de sardinha' ou um apelido. "
        + "Traga ideia nova, responda ao que foi dito, discorde quando fizer sentido, faça uma pergunta às vezes. "
        + "Nada de ofensa pesada, ameaça ou assunto impróprio.";
    String pedido;
    switch (momento) {
      case "abrir":
        pedido = tema.isEmpty() ? "Puxe um assunto interessante e curioso para conversar com " + ele + " (o usuário está ouvindo)."
            : "O usuário pediu para vocês conversarem sobre: " + tema + ". Abra a conversa dando a sua opinião e provoque o colega.";
        break;
      case "fechar":
        pedido = "Conversa até aqui:\n" + conversa + "\nEsta é a ÚLTIMA fala: feche a conversa com uma conclusão curta e espirituosa"
            + (tema.isEmpty() ? "." : " sobre: " + tema + ".");
        break;
      case "mesa_primeiro":
        pedido = "Vocês três (você, o colega e o usuário) estão conversando juntos.\nConversa até aqui:\n" + conversa
            + "\nResponda ao que o usuário acabou de dizer. Depois de você, o colega vai comentar.";
        break;
      case "mesa_segundo":
        pedido = "Vocês três (você, o colega e o usuário) estão conversando juntos.\nConversa até aqui:\n" + conversa
            + "\nO colega acabou de responder ao usuário. Comente: complemente, discorde ou zoe a resposta dele, e ajude o usuário. "
            + "No máximo 30 palavras.";
        break;
      default:
        pedido = (tema.isEmpty() ? "" : "Tema: " + tema + "\n") + "Conversa até aqui:\n" + conversa + "\nSua vez de falar.";
    }
    String r = rapido(chave, sistema, pedido).trim();
    r = r.replaceAll("^(?i)(" + eu + "|" + ele + ")\\s*:\\s*", "").replaceAll("[*_#]", "").trim();
    // por segurança, tira os nomes que acordariam os apps
    r = r.replaceAll("(?i)\\b(ul" + "tron|jar" + "vis|jarbas)\\b", "colega");
    return r;
  }

  /** O modelo rápido do Gemini, sem "pensar" demais: a fala sai em 1 a 2 segundos. */
  private static String rapido(String chave, String sistema, String pedido) throws Exception {
    String[] modelos = {"gemini-3.1-flash-lite", "gemini-2.5-flash-lite", "gemini-2.5-flash"};
    Exception ultimo = null;
    for (String modelo : modelos) {
      try {
        JSONObject config = new JSONObject().put("maxOutputTokens", 220).put("temperature", 1.0);
        if (modelo.startsWith("gemini-2.5")) config.put("thinkingConfig", new JSONObject().put("thinkingBudget", 0));
        JSONObject corpo = new JSONObject()
            .put("system_instruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", sistema))))
            .put("contents", new JSONArray().put(new JSONObject().put("role", "user")
                .put("parts", new JSONArray().put(new JSONObject().put("text", pedido)))))
            .put("generationConfig", config);
        HttpURLConnection h = (HttpURLConnection) new URL("https://generativelanguage.googleapis.com/v1beta/models/" + modelo
            + ":generateContent").openConnection();
        h.setRequestMethod("POST");
        h.setDoOutput(true);
        h.setConnectTimeout(8000);
        h.setReadTimeout(20000);
        h.setRequestProperty("x-goog-api-key", chave);
        h.setRequestProperty("content-type", "application/json");
        try (OutputStream os = h.getOutputStream()) {
          os.write(corpo.toString().getBytes(StandardCharsets.UTF_8));
        }
        int cod = h.getResponseCode();
        if (cod != 200) {
          h.disconnect();
          if (cod == 401 || cod == 403) throw new Exception("chave recusada");
          ultimo = new Exception("Gemini " + cod);
          continue; // modelo indisponível ou limite: tenta o próximo
        }
        String txt;
        try (InputStream is = h.getInputStream()) {
          java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
          byte[] b = new byte[8192];
          int n;
          while ((n = is.read(b)) > 0) bo.write(b, 0, n);
          txt = bo.toString("UTF-8");
        }
        JSONArray partes = new JSONObject(txt).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts");
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < partes.length(); k++) if (!partes.getJSONObject(k).optBoolean("thought")) sb.append(partes.getJSONObject(k).optString("text"));
        if (sb.toString().trim().isEmpty()) continue;
        return sb.toString();
      } catch (Exception e) {
        if ("chave recusada".equals(e.getMessage())) throw e;
        ultimo = e;
      }
    }
    throw ultimo == null ? new Exception("sem resposta") : ultimo;
  }

  // ---------- recado entre os dois apps ----------
  private static void enviar(Context c, String tipo, JSONArray h, String tema, int restantes, String modo) {
    Intent i = new Intent().setComponent(new ComponentName(pacoteDoOutro(c), pacoteDoOutro(c) + ".Dialogo$Recebe"))
        .putExtra("segredo", SEGREDO).putExtra("tipo", tipo).putExtra("hist", h == null ? "" : h.toString())
        .putExtra("tema", tema).putExtra("restantes", restantes).putExtra("modo", modo)
        .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES | Intent.FLAG_RECEIVER_FOREGROUND); // entrega na hora, sem fila
    try {
      c.sendBroadcast(i);
    } catch (Exception ignorado) {
    }
  }

  private static void encerrar(Context c, boolean avisarOutro) {
    parado = true;
    synchronized (Dialogo.class) {
      if (proxima != null) proxima.cancel(true);
      proxima = null;
    }
    prefs(c).edit().putBoolean("dialogo_ativo", false).apply();
    try {
      ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(7100);
    } catch (Exception ignorado) {
    }
    UI.postDelayed(() -> Escuta.retomar(c), 1500);
    if (avisarOutro) enviar(c, "parar", null, "", 0, "");
  }

  private static void avisoComParar(Context c, String tema) {
    try {
      NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
      nm.createNotificationChannel(new NotificationChannel("dialogo", "Conversa entre IAs", NotificationManager.IMPORTANCE_LOW));
      PendingIntent parar = PendingIntent.getBroadcast(c, 7101, new Intent(c, Recebe.class).putExtra("segredo", SEGREDO)
          .putExtra("tipo", "parar_aqui"), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
      Notification n = new Notification.Builder(c, "dialogo")
          .setContentTitle(capital(meuNome(c)) + " e " + capital(nomeDoOutro(c)) + " conversando")
          .setContentText(tema.isEmpty() ? "Papo livre" : tema)
          .setSmallIcon(android.R.drawable.stat_notify_chat)
          .setOngoing(true)
          .addAction(new Notification.Action.Builder(null, "Parar", parar).build())
          .build();
      nm.notify(7100, n);
    } catch (Exception ignorado) {
    }
  }

  // ---------- a vez de cada um ----------
  // o que o outro está falando agora e a minha resposta já sendo pensada
  private static final ExecutorService PENSAR = Executors.newSingleThreadExecutor();
  private static Future<String> proxima;
  private static JSONArray histDaVez;
  private static String temaDaVez = "", modoDaVez = "";
  private static int restantesDaVez;

  public static class Recebe extends BroadcastReceiver {
    @Override
    public void onReceive(Context contexto, Intent i) {
      if (!SEGREDO.equals(i.getStringExtra("segredo"))) return;
      final Context c = contexto.getApplicationContext();
      final String tipo = i.getStringExtra("tipo") == null ? "" : i.getStringExtra("tipo");
      final String modo = i.getStringExtra("modo") == null ? "" : i.getStringExtra("modo");
      final String tema = i.getStringExtra("tema") == null ? "" : i.getStringExtra("tema");
      final int restantes = i.getIntExtra("restantes", 0);
      switch (tipo) {
        case "parar":
        case "parar_aqui":
          encerrar(c, tipo.equals("parar_aqui"));
          VozPropria.parar();
          pararGoogle();
          return;
        case "eco": // o outro comentou na conversa a três: guarda para o contexto
          try {
            guardar(c, new JSONArray(i.getStringExtra("hist")));
          } catch (Exception ignorado) {
          }
          return;
        case "erro":
          encerrar(c, false);
          Proativo.notificar(c, 7102, "Conversa entre IAs", "O " + capital(nomeDoOutro(c))
              + " não conseguiu responder (sem internet ou sem a chave do Gemini).", new Intent(c, MainActivity.class));
          return;
        case "texto": { // o outro vai falar isto: já começo a pensar a minha resposta
          Escuta.pausar(c); // antes dele abrir a boca: nada de um acordar o outro
          if (modo.equals("debate")) {
            parado = false;
            prefs(c).edit().putBoolean("dialogo_ativo", true).apply();
          }
          JSONArray h;
          try {
            h = new JSONArray(i.getStringExtra("hist"));
          } catch (Exception e) {
            h = new JSONArray();
          }
          final JSONArray hist = h;
          final String chave = prefs(c).getString("chave", "");
          synchronized (Dialogo.class) {
            histDaVez = hist;
            temaDaVez = tema;
            modoDaVez = modo;
            restantesDaVez = restantes;
            if (proxima != null) proxima.cancel(true);
            proxima = restantes <= 0 || chave.isEmpty() ? null : PENSAR.submit(() ->
                gerar(c, chave, hist, tema, modo.equals("mesa") ? "mesa_segundo" : restantes <= 1 ? "fechar" : "continuar"));
          }
          if (chave.isEmpty()) {
            enviar(c, "erro", null, "", 0, "");
            encerrar(c, false);
          }
          return;
        }
        case "pronto": { // o outro terminou de falar: a vez é minha
          final PendingResult fim = goAsync();
          new Thread(() -> {
            try {
              falarMinhaParte(c);
            } finally {
              fim.finish();
            }
          }).start();
          return;
        }
        default:
      }
    }
  }

  /** Pega a resposta (já pensada, quase sempre), espera o silêncio e fala; antes, manda o texto para o outro já ir pensando. */
  private static void falarMinhaParte(Context c) {
    Future<String> f;
    JSONArray h;
    String tema, modo;
    int restantes;
    synchronized (Dialogo.class) {
      f = proxima;
      h = histDaVez;
      tema = temaDaVez;
      modo = modoDaVez;
      restantes = restantesDaVez;
      proxima = null;
    }
    if (f == null || h == null || (parado && modo.equals("debate"))) return;
    String fala;
    try {
      fala = f.get(25, TimeUnit.SECONDS);
    } catch (Exception e) {
      enviar(c, "erro", null, "", 0, "");
      encerrar(c, false);
      return;
    }
    if (parado && modo.equals("debate")) return;
    try {
      h.put(new JSONObject().put("q", meuNome(c)).put("f", fala));
    } catch (Exception ignorado) {
    }
    final int depois = restantes - 1;
    if (modo.equals("debate") && depois > 0) enviar(c, "texto", h, tema, depois, "debate"); // o outro já vai pensando
    final Object trava = new Object();
    final boolean[] acabou = {false};
    minhaVez(c, fala, () -> {
      synchronized (trava) {
        acabou[0] = true;
        trava.notifyAll();
      }
    });
    synchronized (trava) {
      long ate = System.currentTimeMillis() + 55000;
      while (!acabou[0] && System.currentTimeMillis() < ate) {
        try {
          trava.wait(300);
        } catch (InterruptedException e) {
          break;
        }
      }
    }
    if (modo.equals("mesa")) {
      enviar(c, "eco", h, "", 0, "mesa");
      UI.postDelayed(() -> Escuta.retomar(c), 1200);
    } else if (parado) {
      // alguém mandou parar enquanto eu falava
    } else if (depois > 0) {
      enviar(c, "pronto", null, tema, 0, "debate");
    } else {
      encerrar(c, true); // fui o último a falar: encerra nos dois
    }
  }

  /** Só fala com o celular em silêncio (ninguém tocando som); avisa "fim" quando a fala acabar DE VERDADE. */
  private static void minhaVez(Context c, String texto, Runnable fim) {
    new Thread(() -> {
      esperarSilencio(c, 6000);
      falar(c, texto, fim);
    }).start();
  }

  /** Espera até nenhum app estar tocando som (vale para a voz do outro, que o isMusicActive não enxerga). */
  private static void esperarSilencio(Context c, long maxMs) {
    AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
    if (am == null) return;
    long ate = System.currentTimeMillis() + maxMs;
    int quietos = 0;
    while (System.currentTimeMillis() < ate && quietos < 3) {
      boolean tocando;
      try {
        tocando = !am.getActivePlaybackConfigurations().isEmpty() || am.isMusicActive();
      } catch (Exception e) {
        tocando = false;
      }
      quietos = tocando ? 0 : quietos + 1;
      try {
        Thread.sleep(120);
      } catch (InterruptedException e) {
        return;
      }
    }
  }

  /** Fala com a voz deste app (a própria do Ultron, ou a do Google), mesmo de madrugada: foi o usuário quem pediu. */
  private static void falar(Context c, String texto, Runnable fim0) {
    // segurança: se a voz não avisar que acabou, depois do tempo estimado eu confiro se o som parou e passo a vez
    final boolean[] foi = {false};
    final Runnable fim = () -> {
      synchronized (foi) {
        if (foi[0]) return;
        foi[0] = true;
      }
      fim0.run();
    };
    int palavras = texto.trim().isEmpty() ? 0 : texto.trim().split("\\s+").length;
    UI.postDelayed(() -> new Thread(() -> {
      esperarSilencio(c, 20000);
      fim.run();
    }).start(), Math.min(40000, 6000 + palavras * 600L));
    UI.post(() -> {
      if (VozPropria.ativa(c) && !VozPropria.forcaGoogle(c)) VozPropria.falar(c, texto, false, fim, () -> google(c, texto, fim));
      else google(c, texto, fim);
    });
  }

  // uma voz do Google só, reaproveitada (criar uma nova a cada fala custa 1 a 2 segundos)
  private static TextToSpeech voz;
  private static boolean vozPronta = false;
  private static final java.util.Map<String, Runnable> FINS = new java.util.HashMap<>();

  private static void pararGoogle() {
    UI.post(() -> {
      if (voz != null) voz.stop();
    });
  }

  private static void google(Context c, String texto, Runnable fim) {
    if (voz != null && vozPronta) {
      dizerGoogle(texto, fim);
      return;
    }
    if (voz != null) { // ainda iniciando: tenta de novo daqui a pouco
      UI.postDelayed(() -> google(c, texto, fim), 300);
      return;
    }
    voz = new TextToSpeech(c.getApplicationContext(), s -> {
      if (s != TextToSpeech.SUCCESS) {
        voz = null;
        fim.run();
        return;
      }
      voz.setLanguage(new Locale("pt", "BR"));
      voz.setPitch(0.8f);
      voz.setSpeechRate(0.95f);
      voz.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
          .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
      voz.setOnUtteranceProgressListener(new UtteranceProgressListener() {
        @Override
        public void onStart(String id) {
        }

        @Override
        public void onDone(String id) {
          acabou(id);
        }

        @Override
        public void onError(String id) {
          acabou(id);
        }

        @Override
        public void onStop(String id, boolean interrompido) {
          acabou(id);
        }
      });
      vozPronta = true;
      dizerGoogle(texto, fim);
    });
  }

  private static void dizerGoogle(String texto, Runnable fim) {
    String id = "dialogo" + System.nanoTime();
    synchronized (FINS) {
      FINS.put(id, fim);
    }
    if (voz.speak(texto, TextToSpeech.QUEUE_FLUSH, new Bundle(), id) != TextToSpeech.SUCCESS) acabou(id);
  }

  private static void acabou(String id) {
    Runnable r;
    synchronized (FINS) {
      r = FINS.remove(id);
    }
    if (r != null) UI.post(r);
  }
}
