package com.ultron.app;

import android.Manifest;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// AGENDA INTELIGENTE: "marca dentista quinta às 3 no centro", "me lembra de pagar a luz amanhã às 9",
// "o que eu tenho hoje?", "minha agenda da semana", "desmarca o dentista".
// Entende a data e a hora falando normal (sem internet). Avisa 1 hora antes; se tiver lugar, calcula quanto tempo
// leva de carro de onde você está e avisa na HORA DE SAIR. "Me lembra de..." avisa na hora exata.
public class Agenda {
  private static final Locale BR = new Locale("pt", "BR");
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern MARCAR = Pattern.compile(U + "(marca|marque|agenda|agende|anota na agenda|anote na agenda|"
      + "coloca na agenda|coloque na agenda|bota na agenda|me lembra de|me lembre de|me lembra que|me lembre que|"
      + "lembrete)[:,]?\\s+(.+)$");
  private static final Pattern LISTAR = Pattern.compile("\\b(o que (eu )?tenho( marcado)?|minha agenda|meus compromissos|"
      + "agenda (de|da|do|pra|para) )\\s*(hoje|amanha|depois de amanha|essa semana|esta semana|semana|"
      + "(?:na )?(?:segunda|terca|quarta|quinta|sexta|sabado|domingo))?");
  private static final Pattern CANCELAR = Pattern.compile(U + "(desmarca|desmarque|cancela|cancele|tira|tire|apaga|apague) "
      + "(?:o |a |os |as )?(?:compromisso |evento |lembrete )?(?:de |do |da )?(.+?)(?: da agenda)?[.!]*$");
  private static final String[] DIAS = {"domingo", "segunda", "terca", "quarta", "quinta", "sexta", "sabado"};
  private static final String[] MESES = {"janeiro", "fevereiro", "marco", "abril", "maio", "junho", "julho", "agosto",
      "setembro", "outubro", "novembro", "dezembro"};
  private static final Pattern HORA = Pattern.compile("\\b(?:as|a|pras|para as|pra|de|ao|lá pelas|la pelas)?\\s*"
      + "(meio dia|meio-dia|meia noite|meia-noite|\\d{1,2}|uma|duas|tres|quatro|cinco|seis|sete|oito|nove|dez|onze|doze)(?:\\s*(?:h|:|horas?|e)\\s*(\\d{2}|meia|quinze|trinta)?)?"
      + "(?:\\s*(?:horas?|h))?(?:\\s+(?:da|de)\\s+(manha|tarde|noite|madrugada))?\\b");

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static JSONArray eventos(Context c) {
    try {
      return new JSONArray(prefs(c).getString("agenda", "[]"));
    } catch (Exception e) {
      return new JSONArray();
    }
  }

  private static void salvar(Context c, JSONArray a) {
    prefs(c).edit().putString("agenda", a.toString()).apply();
  }

  // =====================================================================
  // Comandos
  // =====================================================================
  static String comando(Context c, String fala) {
    String orig = fala.trim();
    String t = Abridor.normalizar(orig);
    Matcher l = LISTAR.matcher(t);
    if (l.find() && !MARCAR.matcher(t).find()) return listar(c, l.group(4) == null ? "hoje" : l.group(4));
    Matcher x = CANCELAR.matcher(t);
    if (x.find()) {
      String r = cancelar(c, x.group(2));
      if (r != null) return r;
    }
    Matcher m = MARCAR.matcher(t);
    if (!m.find()) return null;
    boolean lembrete = m.group(1).startsWith("me lembr") || m.group(1).equals("lembrete");
    return marcar(c, m.group(2), lembrete);
  }

  private static String marcar(Context c, String resto, boolean lembrete) {
    Calendar agora = Calendar.getInstance();
    Calendar q = (Calendar) agora.clone();
    q.set(Calendar.SECOND, 0);
    q.set(Calendar.MILLISECOND, 0);
    String txt = " " + resto + " ";
    boolean temDia = false;

    // ---- o dia
    Matcher dm = Pattern.compile("\\b(?:no )?dia (\\d{1,2})(?: de (" + String.join("|", MESES) + "))?\\b").matcher(txt);
    if (txt.contains(" depois de amanha ")) {
      q.add(Calendar.DAY_OF_MONTH, 2);
      txt = txt.replace(" depois de amanha ", " ");
      temDia = true;
    } else if (txt.contains(" amanha ")) {
      q.add(Calendar.DAY_OF_MONTH, 1);
      txt = txt.replace(" amanha ", " ");
      temDia = true;
    } else if (txt.contains(" hoje ")) {
      txt = txt.replace(" hoje ", " ");
      temDia = true;
    } else if (dm.find()) {
      int dia = Integer.parseInt(dm.group(1));
      if (dm.group(2) != null) {
        for (int i = 0; i < 12; i++) if (MESES[i].equals(dm.group(2))) q.set(Calendar.MONTH, i);
      }
      q.set(Calendar.DAY_OF_MONTH, Math.min(dia, q.getActualMaximum(Calendar.DAY_OF_MONTH)));
      if (q.before(agora) && dm.group(2) == null) q.add(Calendar.MONTH, 1);
      else if (q.before(agora)) q.add(Calendar.YEAR, 1);
      txt = txt.replace(dm.group(0), " ");
      temDia = true;
    } else {
      for (int i = 0; i < 7; i++) {
        Matcher w = Pattern.compile("\\b(?:na |nessa |nesta |na proxima |proxima |no |nesse |neste |no proximo |proximo )?"
            + DIAS[i] + "(?:-feira| feira)?\\b").matcher(txt);
        if (w.find()) {
          int alvo = i + 1; // Calendar: domingo = 1
          int hoje = q.get(Calendar.DAY_OF_WEEK);
          int falta = (alvo - hoje + 7) % 7;
          q.add(Calendar.DAY_OF_MONTH, falta);
          txt = txt.replace(w.group(0), " ");
          temDia = true;
          break;
        }
      }
    }

    // ---- a hora
    Matcher hm = HORA.matcher(txt);
    boolean temHora = false;
    while (hm.find()) {
      String h0 = hm.group(1);
      boolean palavra = h0.startsWith("mei");
      boolean temMarca = hm.group(0).matches(".*\\b(as|pras|para as|meio|meia|h|horas?|:|manha|tarde|noite|madrugada)\\b.*")
          || hm.group(0).contains(":");
      if (!palavra && !temMarca) continue; // um número solto ("2 pães") não é hora
      int h = palavra ? (h0.startsWith("meio") ? 12 : 0) : h0.matches("\\d+") ? Integer.parseInt(h0) : numero(h0);
      if (h > 23) continue;
      String mm = hm.group(2);
      int min = mm == null ? 0 : mm.equals("meia") || mm.equals("trinta") ? 30 : mm.equals("quinze") ? 15 : Integer.parseInt(mm);
      String per = hm.group(3);
      if (per != null) {
        if ((per.equals("tarde") || per.equals("noite")) && h < 12) h += 12;
        if (per.equals("noite") && h == 24) h = 0;
      } else if (!palavra && h >= 1 && h <= 7) {
        h += 12; // "dentista às 3" é de tarde
      }
      if (min > 59) continue;
      q.set(Calendar.HOUR_OF_DAY, h % 24);
      q.set(Calendar.MINUTE, min);
      txt = txt.replace(hm.group(0), " ");
      temHora = true;
      break;
    }
    if (!temHora) {
      if (!temDia) return null; // sem dia e sem hora não é agenda ("marca um gol")
      q.set(Calendar.HOUR_OF_DAY, 9);
      q.set(Calendar.MINUTE, 0);
    }
    if (!temDia && q.before(agora)) q.add(Calendar.DAY_OF_MONTH, 1);
    if (temDia && q.before(agora)) {
      if (q.get(Calendar.DAY_OF_YEAR) == agora.get(Calendar.DAY_OF_YEAR)) return "Esse horário de hoje já passou, chefe.";
      q.add(Calendar.DAY_OF_MONTH, 7); // "quinta" falado na quinta depois da hora: a próxima
    }

    // ---- o que é e onde
    String titulo = txt.replaceAll("\\s+", " ").trim();
    String lugar = "";
    Matcher lm = Pattern.compile("^(.+?)\\s+(?:no|na|em|nos|nas)\\s+(.+)$").matcher(titulo);
    if (lm.find() && !lembrete) {
      titulo = lm.group(1).trim();
      lugar = lm.group(2).trim();
    }
    titulo = titulo.replaceAll("^(o |a |um |uma |de |do |da |que )+", "").replaceAll("[.,!?]+$", "").trim();
    if (titulo.isEmpty()) titulo = lembrete ? "lembrete" : "compromisso";
    titulo = titulo.substring(0, 1).toUpperCase(BR) + titulo.substring(1);

    try {
      JSONObject e = new JSONObject().put("id", System.currentTimeMillis()).put("titulo", titulo)
          .put("inicio", q.getTimeInMillis()).put("lugar", lugar).put("lembrete", lembrete);
      JSONArray a = eventos(c);
      a.put(e);
      salvar(c, a);
      agendar(c, e);
    } catch (Exception ex) {
      return "Não consegui anotar, chefe.";
    }
    String quando = falarQuando(q);
    if (lembrete) return "Anotado: " + titulo + ", " + quando + ". Na hora eu te lembro, chefe.";
    return "Marcado: " + titulo + ", " + quando + (lugar.isEmpty() ? "" : ", em " + lugar)
        + (lugar.isEmpty() ? ". Te aviso 1 hora antes, chefe." : ". Te aviso na hora de sair, contando o trânsito, chefe.");
  }

  private static int numero(String p) {
    String[] n = {"zero", "uma", "duas", "tres", "quatro", "cinco", "seis", "sete", "oito", "nove", "dez", "onze", "doze"};
    for (int i = 0; i < n.length; i++) if (n[i].equals(p)) return i;
    return 99;
  }

  private static String falarQuando(Calendar q) {
    Calendar hoje = Calendar.getInstance();
    int dif = q.get(Calendar.DAY_OF_YEAR) - hoje.get(Calendar.DAY_OF_YEAR)
        + (q.get(Calendar.YEAR) - hoje.get(Calendar.YEAR)) * 365;
    String dia = dif == 0 ? "hoje" : dif == 1 ? "amanhã" : dif < 7
        ? new SimpleDateFormat("EEEE", BR).format(q.getTime()) : new SimpleDateFormat("EEEE, d 'de' MMMM", BR).format(q.getTime());
    int h = q.get(Calendar.HOUR_OF_DAY), m = q.get(Calendar.MINUTE);
    return dia + " às " + (m == 0 ? h + "h" : String.format(Locale.ROOT, "%dh%02d", h, m));
  }

  private static String listar(Context c, String quando) {
    Calendar ini = Calendar.getInstance();
    Calendar fim = Calendar.getInstance();
    ini.set(Calendar.HOUR_OF_DAY, 0);
    ini.set(Calendar.MINUTE, 0);
    String nome = "hoje";
    if (quando.contains("amanha") && !quando.contains("depois")) {
      ini.add(Calendar.DAY_OF_MONTH, 1);
      nome = "amanhã";
    } else if (quando.contains("depois")) {
      ini.add(Calendar.DAY_OF_MONTH, 2);
      nome = "depois de amanhã";
    } else if (quando.contains("semana")) {
      nome = "nos próximos 7 dias";
    } else {
      for (int i = 0; i < 7; i++) {
        if (quando.contains(DIAS[i])) {
          ini.add(Calendar.DAY_OF_MONTH, (i + 1 - ini.get(Calendar.DAY_OF_WEEK) + 7) % 7);
          nome = "na " + new SimpleDateFormat("EEEE", BR).format(ini.getTime());
        }
      }
    }
    fim.setTimeInMillis(ini.getTimeInMillis());
    fim.add(Calendar.DAY_OF_MONTH, quando.contains("semana") ? 7 : 1);
    if (nome.equals("hoje")) ini = Calendar.getInstance(); // de agora em diante
    JSONArray a = eventos(c);
    List<JSONObject> achados = new ArrayList<>();
    for (int i = 0; i < a.length(); i++) {
      JSONObject e = a.optJSONObject(i);
      long t = e.optLong("inicio");
      if (t >= ini.getTimeInMillis() && t < fim.getTimeInMillis()) achados.add(e);
    }
    achados.sort((x, y) -> Long.compare(x.optLong("inicio"), y.optLong("inicio")));
    if (achados.isEmpty()) return "Nada marcado " + nome + ", chefe. Agenda livre.";
    List<String> ls = new ArrayList<>();
    for (JSONObject e : achados) {
      Calendar q = Calendar.getInstance();
      q.setTimeInMillis(e.optLong("inicio"));
      ls.add(e.optString("titulo") + (quando.contains("semana") ? ", " + falarQuando(q) : " às "
          + String.format(Locale.ROOT, "%dh%02d", q.get(Calendar.HOUR_OF_DAY), q.get(Calendar.MINUTE)).replace("h00", "h"))
          + (e.optString("lugar").isEmpty() ? "" : ", em " + e.optString("lugar")));
    }
    return "Você tem " + nome + ": " + String.join("; ", ls) + ".";
  }

  private static String cancelar(Context c, String falado) {
    String f = Abridor.normalizar(falado).trim();
    if (f.isEmpty()) return null;
    JSONArray a = eventos(c), fica = new JSONArray();
    String tirado = null;
    for (int i = 0; i < a.length(); i++) {
      JSONObject e = a.optJSONObject(i);
      String t = Abridor.normalizar(e.optString("titulo"));
      if (tirado == null && (t.equals(f) || t.contains(f) || f.contains(t))) {
        tirado = e.optString("titulo");
        cancelarAlarmes(c, e.optLong("id"));
      } else {
        fica.put(e);
      }
    }
    if (tirado == null) return null; // não era da agenda: outro comando cuida ("cancela o alarme")
    salvar(c, fica);
    return "Desmarquei " + tirado + ", chefe.";
  }

  // =====================================================================
  // Avisos
  // =====================================================================
  private static final String AVISO = "com.ultron.app.AGENDA_AVISO", CALCULAR = "com.ultron.app.AGENDA_SAIDA";

  private static PendingIntent pendente(Context c, String acao, long id) {
    Intent i = new Intent(c, Alarme.class).setAction(acao).putExtra("id", id);
    int cod = (int) (id % 100000) * 2 + (acao.equals(AVISO) ? 0 : 1);
    return PendingIntent.getBroadcast(c, cod, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
  }

  private static void marcarAlarme(Context c, String acao, long id, long quando) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (am == null || quando <= System.currentTimeMillis()) return;
    PendingIntent p = pendente(c, acao, id);
    try {
      if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, p);
      else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, p);
    } catch (SecurityException e) {
      am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, p);
    }
  }

  private static void cancelarAlarmes(Context c, long id) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (am == null) return;
    am.cancel(pendente(c, AVISO, id));
    am.cancel(pendente(c, CALCULAR, id));
  }

  private static void agendar(Context c, JSONObject e) {
    long id = e.optLong("id"), ini = e.optLong("inicio");
    if (e.optBoolean("lembrete")) {
      marcarAlarme(c, AVISO, id, ini);
      return;
    }
    marcarAlarme(c, AVISO, id, ini - 60 * 60000L);
    if (!e.optString("lugar").isEmpty()) {
      // 3 h antes calcula o trânsito e troca o aviso pela hora de sair
      long calc = Math.max(System.currentTimeMillis() + 5000, ini - 3 * 3600000L);
      marcarAlarme(c, CALCULAR, id, calc);
    }
  }

  /** Depois de reiniciar o celular os alarmes somem: marca tudo de novo (chamado pelo Proativo). */
  static void reagendar(Context c) {
    JSONArray a = eventos(c), fica = new JSONArray();
    long limite = System.currentTimeMillis() - 24 * 3600000L;
    for (int i = 0; i < a.length(); i++) {
      JSONObject e = a.optJSONObject(i);
      if (e.optLong("inicio") < limite) continue; // limpa os antigos
      fica.put(e);
      agendar(c, e);
    }
    salvar(c, fica);
  }

  private static JSONObject achar(Context c, long id) {
    JSONArray a = eventos(c);
    for (int i = 0; i < a.length(); i++) if (a.optJSONObject(i).optLong("id") == id) return a.optJSONObject(i);
    return null;
  }

  public static class Alarme extends BroadcastReceiver {
    @Override
    public void onReceive(Context contexto, Intent i) {
      Context c = contexto.getApplicationContext();
      JSONObject e = achar(c, i.getLongExtra("id", -1));
      if (e == null) return;
      if (CALCULAR.equals(i.getAction())) {
        PendingResult fim = goAsync();
        new Thread(() -> {
          try {
            calcularSaida(c, e);
          } finally {
            fim.finish();
          }
        }).start();
        return;
      }
      Calendar q = Calendar.getInstance();
      q.setTimeInMillis(e.optLong("inicio"));
      String texto = e.optBoolean("lembrete") ? "Chefe, lembrete: " + e.optString("titulo") + "."
          : e.has("saida") ? "Chefe, hora de sair para " + e.optString("titulo") + ": " + e.optInt("minutos")
          + " minutos de carro até " + e.optString("lugar") + ". Chega às "
          + String.format(Locale.ROOT, "%dh%02d", q.get(Calendar.HOUR_OF_DAY), q.get(Calendar.MINUTE)) + "."
          : "Chefe, daqui a 1 hora: " + e.optString("titulo") + (e.optString("lugar").isEmpty() ? "" : ", em "
          + e.optString("lugar")) + ".";
      Proativo.notificar(c, 7300 + (int) (e.optLong("id") % 50), "Agenda: " + e.optString("titulo"), texto,
          new Intent(c, MainActivity.class));
      Proativo.dizer(c, texto, () -> { });
    }
  }

  /** Onde você está → onde é o compromisso, de carro (OpenStreetMap, grátis). Ajusta o aviso para a hora de sair. */
  private static void calcularSaida(Context c, JSONObject e) {
    try {
      if (c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
          && c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return;
      LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
      Location aqui = null;
      for (String prov : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER}) {
        Location l = lm.getLastKnownLocation(prov);
        if (l != null && (aqui == null || l.getTime() > aqui.getTime())) aqui = l;
      }
      if (aqui == null) return;
      String cidade = prefs(c).getString("cidade", "");
      String busca = e.optString("lugar") + (cidade.isEmpty() ? "" : ", " + cidade);
      JSONArray g = new JSONArray(baixar("https://nominatim.openstreetmap.org/search?format=json&limit=1&countrycodes=br&q="
          + URLEncoder.encode(busca, "UTF-8")));
      if (g.length() == 0) return;
      double lat = g.getJSONObject(0).getDouble("lat"), lon = g.getJSONObject(0).getDouble("lon");
      JSONObject rota = new JSONObject(baixar(String.format(Locale.ROOT,
          "https://router.project-osrm.org/route/v1/driving/%f,%f;%f,%f?overview=false",
          aqui.getLongitude(), aqui.getLatitude(), lon, lat)));
      double seg = rota.getJSONArray("routes").getJSONObject(0).getDouble("duration");
      int minutos = (int) Math.ceil(seg * 1.3 / 60); // folga para o trânsito
      long saida = e.optLong("inicio") - (minutos + 10) * 60000L;
      // guarda e troca o aviso de 1 hora pela hora de sair
      JSONArray a = eventos(c);
      for (int i = 0; i < a.length(); i++) {
        JSONObject x = a.optJSONObject(i);
        if (x.optLong("id") == e.optLong("id")) x.put("saida", saida).put("minutos", minutos);
      }
      salvar(c, a);
      long id = e.optLong("id");
      AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
      if (am != null) am.cancel(pendente(c, AVISO, id));
      marcarAlarme(c, AVISO, id, Math.max(saida, System.currentTimeMillis() + 5000));
    } catch (Exception ignorado) {
      // fica o aviso de 1 hora antes
    }
  }

  private static String baixar(String endereco) throws Exception {
    HttpURLConnection h = (HttpURLConnection) new URL(endereco).openConnection();
    h.setConnectTimeout(10000);
    h.setReadTimeout(15000);
    h.setRequestProperty("User-Agent", "ULTRON-assistente-pessoal/1.0");
    StringBuilder sb = new StringBuilder();
    try (BufferedReader br = new BufferedReader(new InputStreamReader(h.getInputStream(), StandardCharsets.UTF_8))) {
      String l;
      while ((l = br.readLine()) != null) sb.append(l);
    } finally {
      h.disconnect();
    }
    return sb.toString();
  }
}
