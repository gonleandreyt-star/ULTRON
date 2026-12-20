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
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;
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
        // eu mesmo falo a abertura e só passo a vez quando terminar (revezamento: nunca falam juntos)
        UI.postDelayed(() -> falar(c, abertura, () -> {
          if (!parado) enviar(c, "vez", h, assunto, FALAS - 1);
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
        // falo a minha resposta e só depois o colega comenta
        UI.postDelayed(() -> falar(c, resposta, () -> enviar(c, "mesa", h, "", 0)), 900);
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
    String r = Agente.gerar(chave, sistema, pedido, false, 300).trim();
    r = r.replaceAll("^(?i)(" + eu + "|" + ele + ")\\s*:\\s*", "").replaceAll("[*_#]", "").trim();
    // por segurança, tira os nomes que acordariam os apps
    r = r.replaceAll("(?i)\\b(ul" + "tron|jar" + "vis|jarbas)\\b", "colega");
    return r;
  }

  // ---------- recado entre os dois apps ----------
  private static void enviar(Context c, String tipo, JSONArray h, String tema, int restantes) {
    Intent i = new Intent().setComponent(new ComponentName(pacoteDoOutro(c), pacoteDoOutro(c) + ".Dialogo$Recebe"))
        .putExtra("segredo", SEGREDO).putExtra("tipo", tipo).putExtra("hist", h == null ? "[]" : h.toString())
        .putExtra("tema", tema).putExtra("restantes", restantes).addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES);
    try {
      c.sendBroadcast(i);
    } catch (Exception ignorado) {
    }
  }

  private static void encerrar(Context c, boolean avisarOutro) {
    parado = true;
    prefs(c).edit().putBoolean("dialogo_ativo", false).apply();
    try {
      ((NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE)).cancel(7100);
    } catch (Exception ignorado) {
    }
    UI.postDelayed(() -> Escuta.retomar(c), 1500);
    if (avisarOutro) enviar(c, "parar", null, "", 0);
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

  public static class Recebe extends BroadcastReceiver {
    @Override
    public void onReceive(Context contexto, Intent i) {
      if (!SEGREDO.equals(i.getStringExtra("segredo"))) return;
      final Context c = contexto.getApplicationContext();
      final String tipo = i.getStringExtra("tipo") == null ? "" : i.getStringExtra("tipo");
      if (tipo.equals("parar") || tipo.equals("parar_aqui")) {
        encerrar(c, tipo.equals("parar_aqui"));
        VozPropria.parar();
        return;
      }
      final String tema = i.getStringExtra("tema") == null ? "" : i.getStringExtra("tema");
      final int restantes = i.getIntExtra("restantes", 0);
      JSONArray h0;
      try {
        h0 = new JSONArray(i.getStringExtra("hist"));
      } catch (Exception e) {
        h0 = new JSONArray();
      }
      final JSONArray h = h0;
      if (tipo.equals("eco")) { // o outro comentou na conversa a três: guarda para o contexto
        guardar(c, h);
        return;
      }
      if (tipo.equals("erro")) {
        encerrar(c, false);
        Proativo.notificar(c, 7102, "Conversa entre IAs", "O " + capital(nomeDoOutro(c)) + " não conseguiu responder (está sem a chave do Gemini?).",
            new Intent(c, MainActivity.class));
        return;
      }
      if (!tipo.equals("vez") && !tipo.equals("mesa")) return;
      Escuta.pausar(c); // já, antes do outro terminar de falar: o nome dele não pode me acordar
      if (tipo.equals("vez")) {
        parado = false;
        prefs(c).edit().putBoolean("dialogo_ativo", true).apply();
      }
      final PendingResult fim = goAsync();
      new Thread(() -> {
        try {
          String chave = prefs(c).getString("chave", "");
          if (chave.isEmpty()) {
            enviar(c, "erro", null, "", 0);
            encerrar(c, false);
            return;
          }
          String fala;
          try {
            fala = gerar(c, chave, h, tema, tipo.equals("mesa") ? "mesa_segundo" : restantes <= 1 ? "fechar" : "continuar");
          } catch (Exception e) {
            enviar(c, "erro", null, "", 0);
            encerrar(c, false);
            return;
          }
          // não precisa esperar som nenhum: o recado só chega quando o outro terminou de falar
          if (parado && tipo.equals("vez")) return;
          h.put(new JSONObject().put("q", meuNome(c)).put("f", fala));
          final Object trava = new Object();
          final boolean[] acabou = {false};
          falar(c, fala, () -> {
            synchronized (trava) {
              acabou[0] = true;
              trava.notifyAll();
            }
          });
          synchronized (trava) {
            long ate = System.currentTimeMillis() + 40000;
            while (!acabou[0] && System.currentTimeMillis() < ate) trava.wait(500);
          }
          if (tipo.equals("mesa")) {
            enviar(c, "eco", h, "", 0);
            UI.postDelayed(() -> Escuta.retomar(c), 1200);
          } else if (parado) {
            // alguém mandou parar enquanto eu falava
          } else if (restantes - 1 > 0) {
            enviar(c, "vez", h, tema, restantes - 1);
          } else {
            encerrar(c, true); // fui o último a falar: encerra nos dois
          }
        } catch (Exception ignorado) {
          encerrar(c, true);
        } finally {
          fim.finish();
        }
      }).start();
    }
  }

  /** Fala com a voz deste app (a própria do Ultron, ou a do Google), mesmo de madrugada: foi o usuário quem pediu. */
  private static void falar(Context c, String texto, Runnable fim0) {
    // segurança: se a voz não avisar que acabou, passo a vez pelo tempo estimado da fala (nunca trava a conversa)
    final boolean[] foi = {false};
    final Runnable fim = () -> {
      if (foi[0]) return;
      foi[0] = true;
      fim0.run();
    };
    int palavras = texto.trim().isEmpty() ? 0 : texto.trim().split("\\s+").length;
    UI.postDelayed(fim, Math.min(45000, 4000 + palavras * 550L));
    UI.post(() -> {
      if (VozPropria.ativa(c) && !VozPropria.forcaGoogle(c)) VozPropria.falar(c, texto, false, fim, () -> google(c, texto, fim));
      else google(c, texto, fim);
    });
  }

  private static void google(Context c, String texto, Runnable fim) {
    final TextToSpeech[] tts = new TextToSpeech[1];
    tts[0] = new TextToSpeech(c, s -> {
      if (s != TextToSpeech.SUCCESS) {
        fim.run();
        return;
      }
      tts[0].setLanguage(new Locale("pt", "BR"));
      tts[0].setPitch(0.8f);
      tts[0].setSpeechRate(0.95f);
      tts[0].setOnUtteranceProgressListener(new UtteranceProgressListener() {
        @Override
        public void onStart(String id) {
        }

        @Override
        public void onDone(String id) {
          UI.post(() -> {
            tts[0].shutdown();
            fim.run();
          });
        }

        @Override
        public void onError(String id) {
          UI.post(() -> {
            tts[0].shutdown();
            fim.run();
          });
        }
      });
      tts[0].speak(texto, TextToSpeech.QUEUE_FLUSH, null, "dialogo");
    });
  }
}
