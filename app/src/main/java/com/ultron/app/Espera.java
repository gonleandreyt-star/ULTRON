package com.ultron.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.SharedPreferences;
import android.service.notification.StatusBarNotification;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// "Me avisa quando a Maria responder": o ULTRON espera uma mensagem de alguém, avisa uma vez quando ela chega
// (mesmo no silencioso, com notificação e vibração), já pergunta se quer responder e para de esperar.
// Também faz os acompanhamentos do "fica de olho" vibrarem quando o celular está no silencioso.
public class Espera {
  private static final String CANAL = "espera";
  private static final long VALIDADE = 24 * 3600_000L; // uma espera vale por 24 horas
  private static final String ACAO = "(?:responder|me responder|mandar mensagem|me mandar mensagem|mandar|me mandar|enviar|me enviar|"
      + "escrever|me escrever|chamar|me chamar|falar comigo|der sinal|aparecer)";
  private static final Pattern AVISA = Pattern.compile("\\b(?:me avisa|me avise|avisa|avise|me fala|me chama|me alerta)\\s+"
      + "(?:assim )?quando\\s+(?:o |a |os |as )?(.+?)\\s+" + ACAO + "\\b");
  private static final Pattern ESPERA = Pattern.compile("\\b(?:espera|espere|aguarda|aguarde|fica esperando|fique esperando)\\s+"
      + "(?:a |o |uma |um )?(?:mensagem|resposta|retorno|e-?mail|zap|whats|whatsapp)\\s+(?:do |da |de |dos |das )(.+?)[.!?]*$");
  private static final Pattern PARAR = Pattern.compile("\\b(?:para|pare|parar|nao precisa (?:mais )?)\\s*(?:de )?(?:esperar|aguardar)"
      + "\\s+(?:a |o |pela |pelo |por )?(?:mensagem |resposta )?(?:do |da |de )?(.+?)[.!?]*$");
  private static final Pattern LISTA = Pattern.compile("\\b(o que|quem) (voce )?(esta|ta) esperando\\b|\\bquais esperas\\b");
  private static final Pattern RESTO = Pattern.compile("\\s+(?:no|pelo|por|via|la no|la pelo)\\s+(?:whatsapp|zap|whats|telegram|instagram|"
      + "e-?mail|sms|messenger)\\b.*$");

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("espera", Context.MODE_PRIVATE);
  }

  /** Lista de esperas válidas: cada item é {quando, nome para comparar, nome como foi falado}. Tira as vencidas. */
  private static List<String[]> esperas(Context c) {
    List<String[]> r = new ArrayList<>();
    long agora = System.currentTimeMillis();
    for (String l : prefs(c).getString("lista", "").split("\n")) {
      String[] p = l.split("\t");
      if (p.length == 3 && agora - Long.parseLong(p[0]) < VALIDADE) r.add(p);
    }
    return r;
  }

  private static void guardar(Context c, List<String[]> lista) {
    StringBuilder sb = new StringBuilder();
    for (String[] p : lista) sb.append(sb.length() == 0 ? "" : "\n").append(p[0]).append('\t').append(p[1]).append('\t').append(p[2]);
    prefs(c).edit().putString("lista", sb.toString()).apply();
  }

  /** Comandos falados. Devolve a resposta ou null. */
  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala);
    Matcher m;
    if (LISTA.matcher(t).find()) {
      List<String[]> l = esperas(c);
      if (l.isEmpty()) return "Não estou esperando mensagem de ninguém, chefe.";
      List<String> nomes = new ArrayList<>();
      for (String[] p : l) nomes.add(p[2]);
      return "Estou esperando mensagem de: " + String.join(", ", nomes) + ".";
    }
    if ((m = PARAR.matcher(t)).find()) {
      String alvo = limpar(m.group(1));
      List<String[]> l = esperas(c);
      boolean tudo = alvo.matches("tudo|todos|todas|ninguem|nada");
      l.removeIf(p -> tudo || p[1].equals(alvo));
      guardar(c, l);
      return tudo ? "Parei de esperar mensagens, chefe." : "Certo, não espero mais " + comoFalou(fala, alvo) + ".";
    }
    if ((m = AVISA.matcher(t)).find() || (m = ESPERA.matcher(t)).find()) {
      String alvo = limpar(m.group(1));
      if (alvo.isEmpty() || alvo.length() > 40) return null;
      List<String[]> l = esperas(c);
      l.removeIf(p -> p[1].equals(alvo));
      String nome = comoFalou(fala, alvo);
      l.add(new String[]{String.valueOf(System.currentTimeMillis()), alvo, nome});
      guardar(c, l);
      return "Combinado, chefe. Assim que " + nome + " mandar mensagem, eu te aviso, mesmo no silencioso. "
          + "Aviso uma vez e paro de esperar.";
    }
    return null;
  }

  /** Recupera o nome como foi falado (com acento e maiúscula): "joao" vira "João", "rh" vira "RH". */
  private static String comoFalou(String fala, String alvo) {
    String[] partes = fala.split("[\\s,.!?]+"), procura = alvo.split(" ");
    for (int i = 0; i + procura.length <= partes.length; i++) {
      boolean igual = true;
      for (int k = 0; k < procura.length && igual; k++) igual = Abridor.normalizar(partes[i + k]).equals(procura[k]);
      if (igual) {
        StringBuilder sb = new StringBuilder();
        for (int k = 0; k < procura.length; k++) {
          String w = partes[i + k];
          sb.append(k == 0 ? "" : " ").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
        }
        return sb.toString();
      }
    }
    return alvo;
  }

  private static String limpar(String s) {
    return RESTO.matcher(s.trim()).replaceAll("").replaceAll("^(o|a|os|as)\\s+", "").trim();
  }

  /**
   * Chamado pelo leitor de notificações. Se era uma mensagem esperada: avisa com notificação, tira da lista e devolve
   * a frase para falar. Se é só um "fica de olho" com o celular no silencioso: vibra e devolve null.
   */
  static String chegou(Context c, StatusBarNotification sbn, String nomeApp, String quem, String onde, String texto,
      boolean podeResponder, boolean vigiado, boolean silencioso) {
    String remetente = Abridor.normalizar(quem);
    List<String[]> l = esperas(c);
    String[] achou = null;
    for (String[] p : l) {
      if (Pattern.compile("\\b" + Pattern.quote(p[1]) + "\\b").matcher(remetente).find()) {
        achou = p;
        break;
      }
    }
    if (achou != null) {
      l.remove(achou);
      guardar(c, l);
      avisar(c, sbn, "Chegou! " + quem + (onde == null ? "" : " " + onde), texto);
      String curto = texto.length() > 200 ? texto.substring(0, 200) + "..." : texto;
      return "Chefe, chegou a mensagem que você estava esperando. " + quem + (onde == null ? "" : " " + onde) + ": " + curto
          + (podeResponder ? ". Quer responder?" : "");
    }
    if (vigiado && silencioso) avisar(c, sbn, "De olho: " + (nomeApp.isEmpty() ? "" : nomeApp + " · ") + quem, texto);
    return null;
  }

  private static void avisar(Context c, StatusBarNotification sbn, String titulo, String texto) {
    try {
      NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
      if (nm.getNotificationChannel(CANAL) == null) {
        NotificationChannel canal = new NotificationChannel(CANAL, "Mensagens esperadas", NotificationManager.IMPORTANCE_HIGH);
        canal.setDescription("Avisos do ULTRON quando chega a mensagem que você pediu para esperar");
        canal.enableVibration(true);
        canal.setVibrationPattern(new long[]{0, 400, 200, 400, 200, 700});
        nm.createNotificationChannel(canal);
      }
      PendingIntent abrir = sbn.getNotification().contentIntent; // tocar abre a conversa no app original
      Notification n = new Notification.Builder(c, CANAL)
          .setSmallIcon(android.R.drawable.stat_notify_chat)
          .setContentTitle("ULTRON · " + titulo)
          .setContentText(texto)
          .setStyle(new Notification.BigTextStyle().bigText(texto))
          .setCategory(Notification.CATEGORY_MESSAGE)
          .setAutoCancel(true)
          .setContentIntent(abrir)
          .build();
      nm.notify((int) (System.currentTimeMillis() & 0xFFFFFF), n);
    } catch (Exception ignorado) {
      // sem permissão de notificação: fica só a voz
    }
  }
}
