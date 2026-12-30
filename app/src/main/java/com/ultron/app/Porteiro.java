package com.ultron.app;

import android.Manifest;
import android.app.Activity;
import android.app.role.RoleManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.ContactsContract;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.telecom.Call;
import android.telecom.CallScreeningService;
import android.telephony.SmsManager;
import android.telephony.TelephonyManager;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// O PORTEIRO: o ULTRON filtra as ligações.
// Contato salvo: anuncia quem é ("Chefe, é a Maria ligando"). Telemarketing (prefixo 0303, obrigatório no Brasil) e
// números que o chefe bloqueou: recusa sozinho. Desconhecido: diz de que região é o DDD e se já ligou antes, e pode
// tocar em silêncio. Ligação perdida de desconhecido: pode mandar um SMS no nome do chefe.
// O Android não deixa nenhum app comum falar dentro da ligação: o porteiro decide e avisa, quem atende é você.
// Comandos: "ativa/desativa o porteiro", "bloqueia o último número", "bloqueia o número 11 9...", "desbloqueia o último
// número", "silencia desconhecidos", "deixa desconhecidos tocarem", "liga/desliga o SMS para desconhecidos",
// "quem ligou?".
public class Porteiro extends CallScreeningService {
  static final int REQ_PAPEL = 31;
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern LIGAR = Pattern.compile(U + "(ativa|ative|liga|ligue|desativa|desative|desliga|desligue) "
      + "(o )?(porteiro|filtro de (chamadas|ligacoes)|atendente de ligacoes)[.!]*$");
  private static final Pattern BLOQUEAR = Pattern.compile(U + "(bloqueia|bloqueie|desbloqueia|desbloqueie) (esse|este|o ultimo|"
      + "o) (numero|telefone|que ligou)(?: ([0-9 ()+-]{8,}))?[.!]*$|" + U + "(bloqueia|bloqueie|desbloqueia|desbloqueie) o numero ([0-9 ()+-]{8,})[.!]*$");
  private static final Pattern SILENCIO = Pattern.compile(U + "(silencia|silencie|deixa|deixe) (os )?(numeros )?desconhecidos"
      + "( tocarem| tocar)?[.!]*$");
  private static final Pattern SMS = Pattern.compile(U + "(liga|ligue|ativa|ative|desliga|desligue|desativa|desative) (o )?sms "
      + "(para|pra|pros|aos) desconhecidos[.!]*$");
  private static final Pattern QUEM = Pattern.compile("\\b(quem (me )?ligou|ligacoes (de hoje|perdidas|recusadas)|"
      + "o que o porteiro fez)\\b");

  private static final Map<String, String> DDD = new HashMap<>();
  static {
    String[] l = {"11:São Paulo capital", "12:São José dos Campos", "13:Santos", "14:Bauru", "15:Sorocaba",
        "16:Ribeirão Preto", "17:São José do Rio Preto", "18:Presidente Prudente", "19:Campinas",
        "21:Rio de Janeiro", "22:Campos dos Goytacazes", "24:Volta Redonda e Petrópolis", "27:Vitória",
        "28:Cachoeiro de Itapemirim", "31:Belo Horizonte", "32:Juiz de Fora", "33:Governador Valadares",
        "34:Uberlândia", "35:sul de Minas", "37:Divinópolis", "38:Montes Claros", "41:Curitiba", "42:Ponta Grossa",
        "43:Londrina", "44:Maringá", "45:Cascavel e Foz do Iguaçu", "46:Francisco Beltrão", "47:Joinville e Blumenau",
        "48:Florianópolis", "49:Chapecó", "51:Porto Alegre", "53:Pelotas", "54:Caxias do Sul", "55:Santa Maria",
        "61:Brasília", "62:Goiânia", "63:Palmas", "64:Rio Verde", "65:Cuiabá", "66:Rondonópolis", "67:Campo Grande",
        "68:Rio Branco", "69:Porto Velho", "71:Salvador", "73:Ilhéus e Itabuna", "74:Juazeiro da Bahia",
        "75:Feira de Santana", "77:Vitória da Conquista", "79:Aracaju", "81:Recife", "82:Maceió", "83:João Pessoa",
        "84:Natal", "85:Fortaleza", "86:Teresina", "87:Petrolina", "88:Juazeiro do Norte", "89:Picos", "91:Belém",
        "92:Manaus", "93:Santarém", "94:Marabá", "95:Boa Vista", "96:Macapá", "97:interior do Amazonas",
        "98:São Luís", "99:Imperatriz"};
    for (String x : l) DDD.put(x.substring(0, 2), x.substring(3));
  }

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static boolean ligado(Context c) {
    return prefs(c).getBoolean("porteiro", false);
  }

  // =====================================================================
  // A ligação chegou (o Android chama isto antes de tocar, para números que não estão nos contatos)
  // =====================================================================
  @Override
  public void onScreenCall(Call.Details d) {
    Context c = getApplicationContext();
    CallResponse.Builder r = new CallResponse.Builder();
    try {
      boolean entrando = Build.VERSION.SDK_INT < 29 || d.getCallDirection() == Call.Details.DIRECTION_INCOMING;
      Uri h = d.getHandle();
      if (!entrando || !ligado(c) || h == null) {
        respondToCall(d, r.build());
        return;
      }
      String numero = soDigitos(h.getSchemeSpecificPart());
      prefs(c).edit().putString("porteiro_ultimo", numero).apply();
      int vezes = contar(c, numero);
      String nacional = nacional(numero);
      if (nacional.startsWith("0303") || bloqueado(c, numero) || Silencio.silenciadoNumero(c, numero)) {
        boolean tele = nacional.startsWith("0303");
        r.setDisallowCall(true).setRejectCall(true).setSkipCallLog(false).setSkipNotification(true);
        respondToCall(d, r.build());
        registrar(c, (tele ? "telemarketing " : "bloqueado ") + falavel(nacional) + ": recusei");
        return;
      }
      boolean silenciar = prefs(c).getBoolean("porteiro_silencio", false);
      if (silenciar && Build.VERSION.SDK_INT >= 29) r.setSilenceCall(true);
      respondToCall(d, r.build());
      String fala = "Chefe, número desconhecido " + origem(nacional)
          + (vezes > 1 ? ". Já ligou " + vezes + " vezes." : ".");
      registrar(c, "desconhecido " + falavel(nacional) + (silenciar ? ": deixei em silêncio" : ": deixei tocar"));
      anunciar(c, fala);
    } catch (Exception e) {
      try {
        respondToCall(d, r.build());
      } catch (Exception ignorado) {
        // a ligação segue normal
      }
    }
  }

  // =====================================================================
  // Estado do telefone: anuncia contatos e cuida da ligação perdida
  // =====================================================================
  public static class Chamada extends BroadcastReceiver {
    @Override
    public void onReceive(Context contexto, Intent i) {
      Context c = contexto.getApplicationContext();
      if ((!ligado(c) && !Fantasma.ativo(c)) || i == null || !TelephonyManager.ACTION_PHONE_STATE_CHANGED.equals(i.getAction())) return;
      String estado = i.getStringExtra(TelephonyManager.EXTRA_STATE);
      @SuppressWarnings("deprecation")
      String num = i.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER);
      SharedPreferences p = prefs(c);
      if (TelephonyManager.EXTRA_STATE_RINGING.equals(estado)) {
        if (num == null) return; // o Android manda duas vezes: uma sem o número
        String n = soDigitos(num);
        if (n.equals(p.getString("chamada_num", "")) && p.getBoolean("chamada_tocando", false)) return;
        p.edit().putString("chamada_num", n).putBoolean("chamada_tocando", true).putBoolean("chamada_atendeu", false).apply();
        String nome = contato(c, n);
        if (Fantasma.ativo(c)) {
          Fantasma.ligou(c, nome != null ? nome : "o número " + falavel(nacional(n)));
          return;
        }
        if (nome != null) anunciar(c, "Chefe, " + nome + " está ligando.");
      } else if (TelephonyManager.EXTRA_STATE_OFFHOOK.equals(estado)) {
        p.edit().putBoolean("chamada_atendeu", true).apply();
      } else if (TelephonyManager.EXTRA_STATE_IDLE.equals(estado)) {
        boolean tocava = p.getBoolean("chamada_tocando", false), atendeu = p.getBoolean("chamada_atendeu", false);
        String n = p.getString("chamada_num", "");
        p.edit().putBoolean("chamada_tocando", false).apply();
        if (!tocava || atendeu || n.isEmpty()) return;
        perdida(c, n);
      }
    }
  }

  /** Ligação perdida de desconhecido: SMS no nome do chefe (se ele ligou essa opção), uma vez por dia por número. */
  private static void perdida(Context c, String numero) {
    SharedPreferences p = prefs(c);
    String nacional = nacional(numero);
    if (!p.getBoolean("porteiro_sms", false) || contato(c, numero) != null || bloqueado(c, numero)
        || nacional.startsWith("0") || nacional.length() < 10) return;
    if (c.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) return;
    String hoje = new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date());
    String k = "porteiro_sms_" + numero;
    if (hoje.equals(p.getString(k, ""))) return;
    String texto = p.getString("porteiro_sms_texto",
        "Oi! Não atendo número desconhecido. Se for importante, me manda mensagem dizendo quem é e o assunto.");
    try {
      SmsManager sms = Build.VERSION.SDK_INT >= 31 ? c.getSystemService(SmsManager.class) : SmsManager.getDefault();
      sms.sendTextMessage(numero, null, texto, null, null);
      p.edit().putString(k, hoje).apply();
      registrar(c, "perdida de " + falavel(nacional) + ": mandei SMS");
    } catch (Exception ignorado) {
      // sem SMS
    }
  }

  // =====================================================================
  // Números
  // =====================================================================
  private static String soDigitos(String s) {
    return s == null ? "" : s.replaceAll("\\D", "");
  }

  /** Sem o 55 e sem o código de operadora: "11988887777", "08001234567" ou "0303...". */
  private static String nacional(String d) {
    if (d.startsWith("55") && d.length() >= 12) d = d.substring(2);
    if (d.matches("0(300|303|500|800|900)\\d*")) return d;
    if (d.startsWith("0") && d.length() >= 12) d = d.substring(3); // 0 + operadora + DDD + número
    else if (d.startsWith("0") && d.length() == 11) d = d.substring(1);
    return d;
  }

  private static String origem(String n) {
    if (n.startsWith("0800")) return "de empresa, 0800";
    if (n.startsWith("0300")) return "de empresa, 0300";
    if (n.startsWith("0500")) return "de pedido de doação, 0500";
    if (n.length() < 10) return "sem DDD";
    String r = DDD.get(n.substring(0, 2));
    return "do DDD " + n.charAt(0) + " " + n.charAt(1) + (r == null ? "" : ", " + r);
  }

  private static String falavel(String n) {
    return n.length() >= 10 ? "(" + n.substring(0, 2) + ") " + n.substring(2) : n;
  }

  private static String contato(Context c, String numero) {
    if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null;
    try (Cursor cur = c.getContentResolver().query(
        Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(numero)),
        new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null)) {
      if (cur != null && cur.moveToFirst()) return cur.getString(0);
    } catch (Exception ignorado) {
      // sem contatos
    }
    return null;
  }

  private static int contar(Context c, String numero) {
    String k = "porteiro_vezes_" + numero;
    int n = prefs(c).getInt(k, 0) + 1;
    prefs(c).edit().putInt(k, n).apply();
    return n;
  }

  private static List<String> bloqueados(Context c) {
    String s = prefs(c).getString("porteiro_bloqueados", "");
    return s.isEmpty() ? new ArrayList<>() : new ArrayList<>(Arrays.asList(s.split(",")));
  }

  private static boolean bloqueado(Context c, String numero) {
    String n = nacional(numero);
    for (String b : bloqueados(c)) if (!b.isEmpty() && (n.endsWith(b) || b.endsWith(n))) return true;
    return false;
  }

  private static void registrar(Context c, String o) {
    String hora = new SimpleDateFormat("dd/MM HH:mm", Locale.ROOT).format(new Date());
    List<String> ls = new ArrayList<>();
    String a = prefs(c).getString("porteiro_log", "");
    if (!a.isEmpty()) ls.addAll(Arrays.asList(a.split("\n")));
    ls.add(hora + " " + o);
    while (ls.size() > 20) ls.remove(0);
    prefs(c).edit().putString("porteiro_log", String.join("\n", ls)).apply();
  }

  // =====================================================================
  // Falar por cima do toque (só com o som ligado)
  // =====================================================================
  private static void anunciar(Context c, String texto) {
    AudioManager som = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
    if (som != null && som.getRingerMode() != AudioManager.RINGER_MODE_NORMAL) return;
    Handler ui = new Handler(Looper.getMainLooper());
    ui.post(() -> {
      final TextToSpeech[] tts = new TextToSpeech[1];
      tts[0] = new TextToSpeech(c, s -> {
        if (s != TextToSpeech.SUCCESS) return;
        tts[0].setLanguage(new Locale("pt", "BR"));
        tts[0].setPitch(0.8f);
        tts[0].setOnUtteranceProgressListener(new UtteranceProgressListener() {
          @Override
          public void onStart(String id) {
          }

          @Override
          public void onDone(String id) {
            ui.post(() -> tts[0].shutdown());
          }

          @Override
          public void onError(String id) {
            ui.post(() -> tts[0].shutdown());
          }
        });
        tts[0].speak(texto, TextToSpeech.QUEUE_FLUSH, null, "porteiro");
      });
    });
  }

  // =====================================================================
  // Comandos de voz
  // =====================================================================
  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    Matcher m = LIGAR.matcher(t);
    if (m.find()) {
      boolean ligar = !m.group(1).startsWith("des");
      prefs(c).edit().putBoolean("porteiro", ligar).apply();
      if (!ligar) return "Porteiro desligado. As ligações passam direto, chefe.";
      return ativar(c);
    }
    if ((m = BLOQUEAR.matcher(t)).find()) {
      String verbo = m.group(1) != null ? m.group(1) : m.group(5);
      String dig = soDigitos(m.group(4) != null ? m.group(4) : m.group(6));
      if (dig.isEmpty()) dig = prefs(c).getString("porteiro_ultimo", "");
      if (dig.isEmpty()) return "Ainda não sei qual número, chefe. Diga: bloqueia o número, e os dígitos.";
      String n = nacional(dig);
      List<String> lista = bloqueados(c);
      boolean desbloquear = verbo.startsWith("des");
      lista.remove(n);
      if (!desbloquear) lista.add(n);
      prefs(c).edit().putString("porteiro_bloqueados", String.join(",", lista)).apply();
      return (desbloquear ? "Desbloqueei " : "Bloqueado: ") + falavel(n) + ", chefe."
          + (ligado(c) || desbloquear ? "" : " Ligue o porteiro para valer: diga ativa o porteiro.");
    }
    if ((m = SILENCIO.matcher(t)).find()) {
      boolean silenciar = m.group(1).startsWith("silenc");
      prefs(c).edit().putBoolean("porteiro_silencio", silenciar).apply();
      return silenciar ? "Desconhecidos vão tocar em silêncio. Eu te digo quem é, chefe."
          : "Desconhecidos voltam a tocar normal, chefe.";
    }
    if ((m = SMS.matcher(t)).find()) {
      boolean ligar = !m.group(1).startsWith("des");
      prefs(c).edit().putBoolean("porteiro_sms", ligar).apply();
      if (ligar && c instanceof Activity && c.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED)
        ((Activity) c).requestPermissions(new String[]{Manifest.permission.SEND_SMS}, 32);
      return ligar ? "Feito: quem for desconhecido e você não atender recebe um SMS pedindo para mandar mensagem, chefe."
          : "Sem SMS para desconhecidos, chefe.";
    }
    if (QUEM.matcher(t).find()) {
      String g = prefs(c).getString("porteiro_log", "");
      if (g.isEmpty()) return "Nenhuma ligação passou pelo porteiro ainda, chefe.";
      String[] ls = g.split("\n");
      List<String> ult = new ArrayList<>();
      for (int i = Math.max(0, ls.length - 5); i < ls.length; i++) ult.add(ls[i].replaceFirst("^\\S+ (\\S+) ", "às $1, "));
      return "Ligações: " + String.join("; ", ult) + ".";
    }
    return null;
  }

  /** Pede ao Android o papel de filtro de chamadas e as permissões do telefone. */
  private static String ativar(Context c) {
    if (Build.VERSION.SDK_INT < 29) return "Este Android é antigo demais para eu filtrar ligações, chefe.";
    List<String> faltam = new ArrayList<>();
    for (String perm : new String[]{Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG,
        Manifest.permission.READ_CONTACTS}) {
      if (c.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) faltam.add(perm);
    }
    RoleManager rm = c.getSystemService(RoleManager.class);
    boolean temPapel = rm != null && rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING);
    if (c instanceof Activity) {
      Activity a = (Activity) c;
      if (!faltam.isEmpty()) a.requestPermissions(faltam.toArray(new String[0]), 33);
      if (!temPapel && rm != null && rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
        try {
          a.startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING), REQ_PAPEL);
        } catch (Exception ignorado) {
          // segue sem o papel
        }
      }
    }
    return "Porteiro ativado, chefe. Autorize o que o Android pedir: telefone, registro de chamadas e o ULTRON como "
        + "app de identificação e spam. Daqui pra frente eu anuncio quem liga e recuso telemarketing.";
  }
}
