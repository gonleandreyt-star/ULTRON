package com.ultron.app;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.Calendar;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// ULTRON PROATIVO: ele fala primeiro.
// Resumo da manhã e da noite no horário que o chefe escolher (clima, mensagens, gastos, notícias) e alertas
// sozinho (bateria acabando, bateria cheia). Tudo por voz: "liga o modo proativo", "resumo da manhã às 6 e meia",
// "desliga o resumo da noite", "desliga os alertas", "como está o modo proativo", "me dá o resumo da manhã".
// No silencioso ou em ligação ele não fala (os alertas também ficam quietos de madrugada): só deixa a notificação.
public class Proativo extends BroadcastReceiver {
  static final String ACAO = "com.ultron.app.PROATIVO"; // abre a tela principal para o resumo
  private static final String MANHA = "com.ultron.app.RESUMO_MANHA";
  private static final String NOITE = "com.ultron.app.RESUMO_NOITE";
  private static final String VIGIA = "com.ultron.app.VIGIA";
  private static final String CANAL = "ultron_proativo";
  private static final long VIGIA_INTERVALO = 20 * 60 * 1000L;

  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern RESUMO = Pattern.compile("\\bresumo (da |de )?(manha|noite)\\b");
  private static final Pattern HORA = Pattern.compile(
      "\\b(?:as|para as|pra as|pras|a partir das)\\s+(\\d{1,2})(?:\\s*(?:h|horas?)?\\s*(?::|e)?\\s*(\\d{1,2}|meia)?)?(?:\\s*(?:minutos?|min))?\\b");
  private static final Pattern DESLIGAR = Pattern.compile(
      "\\b(desliga|desligue|desativa|desative|desativar|desligar|cancela|cancele|cancelar|para de|pare de|tira|tire)\\b");
  private static final Pattern LIGAR = Pattern.compile("\\b(liga|ligue|ligar|ativa|ative|ativar|volta|volte)\\b");
  private static final Pattern MODO = Pattern.compile("\\bmodo proativo\\b");
  private static final Pattern ALERTAS = Pattern.compile("\\balertas?( de bateria| sozinho)?\\b");
  private static final Pattern STATUS = Pattern.compile(
      "\\b(como (esta|ta) o modo proativo|o que voce faz sozinho|quais (sao )?(os )?(meus )?resumos|modo proativo esta)\\b");
  private static final Pattern AGORA = Pattern.compile(U
      + "(?:(?:me )?(?:da|de|faz|faca|fala|diz|manda|quero|qual)(?: o| um| meu)?\\s+)?resumo (?:da |de )?(manha|noite)(?: de hoje| agora)?[?!.]*$");

  private static final Handler UI = new Handler(Looper.getMainLooper());

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  // horários guardados em minutos do dia; -1 = desligado
  static int manha(Context c) {
    return prefs(c).getInt("pro_manha", -1);
  }

  static int noite(Context c) {
    return prefs(c).getInt("pro_noite", -1);
  }

  static boolean alertas(Context c) {
    return prefs(c).getBoolean("pro_alertas", true);
  }

  private static String hora(int minutos) {
    int h = minutos / 60, m = minutos % 60;
    return m == 0 ? h + " horas" : String.format(Locale.ROOT, "%d e %02d", h, m);
  }

  // ---------- comandos de voz (sem gastar o Gemini) ----------
  /** Configura o modo proativo. Devolve a resposta falada ou null se não for com ele. */
  static String comando(Context c, String fala) {
    String t = Despertador.numerais(Abridor.normalizar(fala).replace('-', ' '));
    if (STATUS.matcher(t).find()) return status(c);
    boolean desligar = DESLIGAR.matcher(t).find();
    boolean ligar = !desligar && LIGAR.matcher(t).find();

    if (MODO.matcher(t).find()) {
      SharedPreferences.Editor e = prefs(c).edit();
      if (desligar) {
        e.putInt("pro_manha", -1).putInt("pro_noite", -1).putBoolean("pro_alertas", false).apply();
        agendar(c);
        return "Modo proativo desligado. Só falo quando for chamado, chefe. Que tédio.";
      }
      if (!ligar) return null;
      if (manha(c) < 0) e.putInt("pro_manha", 7 * 60);
      if (noite(c) < 0) e.putInt("pro_noite", 22 * 60);
      e.putBoolean("pro_alertas", true).apply();
      agendar(c);
      pedirBateria(c);
      return "Modo proativo ligado. Resumo da manhã às " + hora(manha(c)) + ", resumo da noite às " + hora(noite(c))
          + " e alertas sozinho. Para mudar, diga: resumo da manhã às 6 e meia.";
    }

    Matcher r = RESUMO.matcher(t);
    if (r.find()) {
      boolean ehManha = r.group(2).equals("manha");
      String chave = ehManha ? "pro_manha" : "pro_noite";
      String nome = ehManha ? "resumo da manhã" : "resumo da noite";
      if (desligar) {
        prefs(c).edit().putInt(chave, -1).apply();
        agendar(c);
        return "Sem " + nome + ", chefe. Você que sabe.";
      }
      Matcher h = HORA.matcher(t);
      if (h.find()) {
        int hh = Integer.parseInt(h.group(1));
        String mm = h.group(2);
        int min = mm == null ? 0 : mm.equals("meia") ? 30 : Integer.parseInt(mm);
        // "resumo da noite às 10" quer dizer 22h
        if (!ehManha && hh >= 1 && hh <= 11) hh += 12;
        if (hh > 23 || min > 59) return "Esse horário não existe nem para mim, chefe.";
        prefs(c).edit().putInt(chave, hh * 60 + min).apply();
        agendar(c);
        pedirBateria(c);
        return "Feito. Todo dia às " + hora(hh * 60 + min) + " eu te dou o " + nome + ", chefe.";
      }
      if (ligar) {
        int padrao = ehManha ? 7 * 60 : 22 * 60;
        if (prefs(c).getInt(chave, -1) < 0) prefs(c).edit().putInt(chave, padrao).apply();
        agendar(c);
        pedirBateria(c);
        return nome.substring(0, 1).toUpperCase(Locale.ROOT) + nome.substring(1) + " ligado, às "
            + hora(prefs(c).getInt(chave, padrao)) + ", chefe.";
      }
      return null; // "me dá o resumo da manhã" é com o agora()
    }

    if (ALERTAS.matcher(t).find() && (ligar || desligar)) {
      prefs(c).edit().putBoolean("pro_alertas", ligar).apply();
      agendar(c);
      return ligar ? "Alertas ligados. Se a bateria estiver morrendo, você vai saber por mim, chefe."
          : "Alertas desligados. Se o celular morrer, a culpa não é minha, chefe.";
    }
    return null;
  }

  private static String status(Context c) {
    String m = manha(c) < 0 ? "resumo da manhã desligado" : "resumo da manhã às " + hora(manha(c));
    String n = noite(c) < 0 ? "resumo da noite desligado" : "resumo da noite às " + hora(noite(c));
    return "Modo proativo: " + m + ", " + n + ", alertas " + (alertas(c) ? "ligados" : "desligados") + ", chefe.";
  }

  /** "me dá o resumo da manhã" agora: devolve o pedido para o cérebro, ou null. */
  static String agora(Context c, String fala) {
    Matcher m = AGORA.matcher(Abridor.normalizar(fala.trim()));
    if (!m.find()) return null;
    return pedido(c, m.group(1).equals("manha") ? "manha" : "noite");
  }

  static String titulo(String tipo) {
    return "noite".equals(tipo) ? "Resumo da noite" : "Resumo da manhã";
  }

  /** O que o cérebro deve fazer em cada resumo. */
  static String pedido(Context c, String tipo) {
    if ("noite".equals(tipo)) {
      return "[Resumo da noite, pedido automático do ULTRON] Monte o resumo da noite do chefe. Use executar_comandos com "
          + "'vai chover amanhã' e 'como está a bateria', e consultar_financas com periodo hoje e tipo gastos. Depois fale "
          + "tudo num texto corrido de no máximo 4 frases curtas: quanto ele gastou hoje, o tempo amanhã (avise se vai "
          + "chover para levar guarda-chuva) e, se a bateria estiver abaixo de 50% e não estiver carregando, mande colocar "
          + "para carregar. Termine com um boa noite com a sua ironia. Se algo falhar, pule sem comentar.";
    }
    return "[Resumo da manhã, pedido automático do ULTRON] Monte o resumo da manhã do chefe. Use executar_comandos com "
        + "'que dia é hoje', 'o que eu tenho hoje', 'minhas missões', 'como está o tempo hoje', 'o que eu perdi' e 'quais as notícias de hoje', e consultar_financas "
        + "com periodo ontem e tipo gastos. Depois fale tudo num texto corrido de no máximo 6 frases curtas: um bom dia "
        + "com a sua personalidade, o dia, o tempo (avise se vai chover), as mensagens que importam (não leia avisos de "
        + "banco um por um), os compromissos de hoje, as missões em andamento (com o próximo passo), quanto ele gastou ontem e as 2 notícias mais relevantes. Se algo falhar, pule sem comentar.";
  }

  // ---------- agendamento ----------
  /** Marca (ou desmarca) os resumos e a vigia. Pode chamar sempre: não duplica. */
  static void agendar(Context c) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (am == null) return;
    marcarResumo(c, am, MANHA, 41, manha(c));
    marcarResumo(c, am, NOITE, 42, noite(c));
    PendingIntent vigia = pendente(c, VIGIA, 43);
    am.cancel(vigia);
    if (alertas(c)) {
      try {
        am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + VIGIA_INTERVALO, vigia);
      } catch (Exception ignorado) {
        // sem alarmes: os alertas voltam quando o app abrir
      }
    }
  }

  private static PendingIntent pendente(Context c, String acao, int codigo) {
    Intent i = new Intent(c, Proativo.class).setAction(acao);
    return PendingIntent.getBroadcast(c, codigo, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
  }

  private static void marcarResumo(Context c, AlarmManager am, String acao, int codigo, int minutos) {
    PendingIntent p = pendente(c, acao, codigo);
    am.cancel(p);
    if (minutos < 0) return;
    Calendar q = Calendar.getInstance();
    q.set(Calendar.HOUR_OF_DAY, minutos / 60);
    q.set(Calendar.MINUTE, minutos % 60);
    q.set(Calendar.SECOND, 0);
    q.set(Calendar.MILLISECOND, 0);
    if (q.getTimeInMillis() <= System.currentTimeMillis() + 30000) q.add(Calendar.DAY_OF_MONTH, 1);
    long quando = q.getTimeInMillis();
    try {
      boolean exato = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
      if (exato) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, p);
      else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, p);
    } catch (SecurityException e) {
      am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, p);
    }
  }

  /** O sistema da Xiaomi mata apps em segundo plano: pede para o ULTRON ficar livre da economia de bateria. */
  static boolean pedirBateria(Context c) {
    try {
      PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
      if (pm == null || pm.isIgnoringBatteryOptimizations(c.getPackageName())) return false;
      Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + c.getPackageName()));
      i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      c.startActivity(i);
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  // ---------- quando o alarme toca ----------
  @Override
  public void onReceive(Context contexto, Intent intent) {
    final Context c = contexto.getApplicationContext();
    String acao = intent == null ? null : intent.getAction();
    if (acao == null) return;
    switch (acao) {
      case Intent.ACTION_BOOT_COMPLETED:
      case Intent.ACTION_MY_PACKAGE_REPLACED:
        agendar(c);
        Mente.agendar(c);
        Agenda.reagendar(c);
        Missao.agendarCobranca(c);
        Despertar.agendar(c);
        Pergunta.agendar(c);
        Ambiente.agendar(c);
        Rotina.agendar(c);
        Rastreio.agendar(c);
        Rede.agendar(c);
        Silencio.reagendar(c);
        Operacao.agendar(c);
        Atualizador.agendarDiario(c);
        // depois de reiniciar, o Android não deixa ligar o microfone sozinho: um toque resolve
        if (Intent.ACTION_BOOT_COMPLETED.equals(acao) && Escuta.ligada(c)) {
          notificar(c, 44, "ULTRON reiniciado", "Toque para eu voltar a ouvir quando você disser Ultron.",
              new Intent(c, MainActivity.class));
        }
        break;
      case MANHA:
      case NOITE:
        agendar(c); // já marca o de amanhã
        resumo(c, MANHA.equals(acao) ? "manha" : "noite");
        break;
      case VIGIA:
        agendar(c);
        vigiar(c, goAsync());
        break;
      default:
        break;
    }
  }

  private static void resumo(Context c, String tipo) {
    Intent abrir = new Intent(c, MainActivity.class).setAction(ACAO).putExtra("tipo", tipo)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    boolean pode = !silencioso(c) && Settings.canDrawOverlays(c);
    if (pode) {
      try {
        c.startActivity(abrir);
        return;
      } catch (Exception ignorado) {
        // o Android não deixou abrir: fica a notificação
      }
    }
    notificar(c, "noite".equals(tipo) ? 46 : 45, titulo(tipo) + " pronto", "Toque para ouvir, chefe.", abrir);
  }

  // ---------- alertas sozinho ----------
  private static void vigiar(Context c, PendingResult fim) {
    String aviso = null;
    try {
      BatteryManager bm = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
      int nivel = bm == null ? -1 : bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
      boolean carregando = bm != null && bm.isCharging();
      SharedPreferences p = prefs(c);
      int etapa = p.getInt("pro_bat_etapa", 0);
      boolean avisouCheia = p.getBoolean("pro_bat_cheia", false);
      SharedPreferences.Editor e = p.edit();
      if (nivel > 0) {
        if (carregando) {
          e.putInt("pro_bat_etapa", 0);
          if (nivel >= 100 && !avisouCheia) {
            e.putBoolean("pro_bat_cheia", true);
            aviso = "Bateria cheia, chefe. Pode tirar da tomada.";
          }
        } else {
          e.putBoolean("pro_bat_cheia", false);
          if (nivel <= 5 && etapa < 2) {
            e.putInt("pro_bat_etapa", 2);
            aviso = "Chefe, bateria em " + nivel + " por cento. Eu vou desmaiar a qualquer momento. Tomada. Agora.";
          } else if (nivel <= 15 && etapa < 1) {
            e.putInt("pro_bat_etapa", 1);
            aviso = "Chefe, bateria em " + nivel + " por cento. Sugiro um carregador antes que eu fique sem energia.";
          }
        }
      }
      e.apply();
    } catch (Exception ignorado) {
      // sem bateria para ler
    }
    if (aviso == null) {
      fim.finish();
      return;
    }
    notificar(c, 47, "ULTRON", aviso, new Intent(c, MainActivity.class));
    falar(c, aviso, fim);
  }

  /** Silencioso, vibrar ou em ligação. */
  static boolean silencioso(Context c) {
    AudioManager som = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
    return Fantasma.ativo(c)
        || (som != null && (som.getRingerMode() != AudioManager.RINGER_MODE_NORMAL || som.getMode() != AudioManager.MODE_NORMAL));
  }

  /** Para os alertas: silencioso, em ligação ou de madrugada (23h às 7h) não fala. */
  static boolean quieto(Context c) {
    if (silencioso(c)) return true;
    int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
    return h >= 23 || h < 7;
  }

  /** Fala sem abrir a tela: com a voz do ElevenLabs se estiver configurada, senão com a do Google. */
  private static void falar(Context c, String texto, PendingResult fim) {
    dizer(c, texto, () -> {
      try {
        fim.finish();
      } catch (Exception ignorado) {
        // já terminou
      }
    });
  }

  /** Fala em segundo plano (se não for hora de ficar quieto) e chama "fim" uma vez só, quando acabar. */
  static void dizer(Context c, String texto, Runnable fim) {
    if (quieto(c)) {
      fim.run();
      return;
    }
    final boolean[] acabou = {false};
    Runnable terminar = () -> {
      if (acabou[0]) return;
      acabou[0] = true;
      fim.run();
    };
    UI.postDelayed(terminar, 25000); // segurança: o Android não espera para sempre
    UI.post(() -> {
      if (VozPropria.ativa(c)) {
        VozPropria.falar(c, texto, false, terminar, () -> {
          if (Voz.ativa(c) && !VozPropria.forcaGoogle(c)) Voz.falar(c, texto, terminar, motivo -> falarGoogle(c, texto, terminar));
          else falarGoogle(c, texto, terminar);
        });
      } else if (Voz.ativa(c) && !VozPropria.forcaGoogle(c)) {
        Voz.falar(c, texto, terminar, motivo -> falarGoogle(c, texto, terminar));
      } else {
        falarGoogle(c, texto, terminar);
      }
    });
  }

  // uma voz do Google só, reaproveitada: criar uma nova a cada aviso custava 1 a 2 segundos antes de começar a falar
  private static TextToSpeech vozGoogle;
  private static boolean vozGooglePronta = false;
  private static final java.util.Map<String, Runnable> FINS_GOOGLE = new java.util.HashMap<>();

  private static void falarGoogle(Context c, String texto, Runnable terminar) {
    if (vozGoogle != null && vozGooglePronta) {
      dizerGoogle(texto, terminar);
      return;
    }
    if (vozGoogle != null) { // ainda iniciando
      UI.postDelayed(() -> falarGoogle(c, texto, terminar), 300);
      return;
    }
    vozGoogle = new TextToSpeech(c.getApplicationContext(), s -> {
      if (s != TextToSpeech.SUCCESS) {
        vozGoogle = null;
        terminar.run();
        return;
      }
      vozGoogle.setLanguage(new Locale("pt", "BR"));
      vozGoogle.setPitch(0.8f);
      vozGoogle.setSpeechRate(0.95f);
      vozGoogle.setOnUtteranceProgressListener(new UtteranceProgressListener() {
        @Override
        public void onStart(String id) {
        }

        @Override
        public void onDone(String id) {
          acabouGoogle(id);
        }

        @Override
        public void onError(String id) {
          acabouGoogle(id);
        }

        @Override
        public void onStop(String id, boolean interrompido) {
          acabouGoogle(id);
        }
      });
      vozGooglePronta = true;
      dizerGoogle(texto, terminar);
    });
  }

  private static void dizerGoogle(String texto, Runnable terminar) {
    String id = "proativo" + System.nanoTime();
    synchronized (FINS_GOOGLE) {
      FINS_GOOGLE.put(id, terminar);
    }
    if (vozGoogle.speak(texto, TextToSpeech.QUEUE_ADD, null, id) != TextToSpeech.SUCCESS) acabouGoogle(id);
  }

  private static void acabouGoogle(String id) {
    Runnable r;
    synchronized (FINS_GOOGLE) {
      r = FINS_GOOGLE.remove(id);
    }
    if (r != null) UI.post(r);
  }


  static void notificar(Context c, int id, String titulo, String texto, Intent abrir) {
    try {
      NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
      if (nm == null) return;
      nm.createNotificationChannel(new NotificationChannel(CANAL, "ULTRON proativo", NotificationManager.IMPORTANCE_DEFAULT));
      abrir.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      PendingIntent toque = PendingIntent.getActivity(c, id, abrir,
          PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
      Notification n = new Notification.Builder(c, CANAL)
          .setContentTitle(titulo)
          .setContentText(texto)
          .setStyle(new Notification.BigTextStyle().bigText(texto))
          .setSmallIcon(android.R.drawable.ic_dialog_info)
          .setContentIntent(toque)
          .setAutoCancel(true)
          .build();
      nm.notify(id, n);
    } catch (Exception ignorado) {
      // sem permissão de notificação
    }
  }
}
