package com.ultron.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.location.Location;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.provider.ContactsContract;
import android.telephony.SmsManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// COPILOTO: "copiloto até o shopping", "me guia até a rodoviária, e avisa a Maria quando eu estiver chegando".
// Acha o destino, calcula distância e tempo, olha se vai chover lá, abre o Google Maps já navegando (a voz das curvas é
// do Maps) e acompanha a viagem: avisa na metade, a 5 minutos do destino (e manda SMS para quem você pediu) e quando chega.
// "Quanto falta?", "cancela o copiloto". A pé: "copiloto a pé até a padaria".
public class Copiloto extends Service {
  private static final Locale BR = new Locale("pt", "BR");
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern IR = Pattern.compile(U + "(?:modo )?(?:copiloto|me guia|me guie)( a pe)?(?: (?:ate|para|pra|pro|ao|a|no|na))? "
      + "(?:o |a |os |as )?(.+?)(?:,? e (?:avisa|avise|manda mensagem para|manda mensagem pra|manda sms para|manda sms pra) "
      + "(?:o |a )?(.+?) quando (?:eu )?(?:chegar|estiver chegando|for chegar|tiver chegando))?[.!]*$");
  private static final Pattern FALTA = Pattern.compile("\\b(quanto (?:tempo )?falta|falta muito|quando (?:eu )?chego|que horas (?:eu )?chego)\\b");
  private static final Pattern PARAR = Pattern.compile(U + "(?:cancela|cancele|para|pare|desliga|desligue|encerra) (?:o )?(?:copiloto|modo copiloto|a navegacao)[.!]*$");
  private static final String CANAL = "copiloto";

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  // ---------- comandos ----------
  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    if (PARAR.matcher(t).find()) {
      boolean tinha = prefs(c).getBoolean("cop_ativo", false);
      parar(c);
      return tinha ? "Copiloto encerrado." : "O copiloto não estava ligado.";
    }
    if (prefs(c).getBoolean("cop_ativo", false) && FALTA.matcher(t).find()) return falta(c);
    Matcher m = IR.matcher(t);
    if (!m.find()) return null;
    if (c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
        && c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
      return "Preciso da permissão de localização. Abra o app, diga \"onde eu estou\" e permita.";
    }
    final boolean ape = m.group(1) != null;
    final String destino = m.group(2).trim();
    final String avisar = m.group(3) == null ? "" : m.group(3).trim();
    String r = Ambiente.foraDaTela(() -> planejar(c, destino, avisar, ape), 40000);
    return r == null ? "Demorei demais para calcular a rota. Confira a internet e o GPS e tente de novo." : r;
  }

  private static String planejar(Context c, String destino, String avisar, boolean ape) throws Exception {
    Location aqui = local(c);
    if (aqui == null) return "Não consegui pegar a sua localização. Ligue o GPS e tente de novo.";
    double[] alvo = salvo(c, destino);
    String nomeAlvo = destino;
    if (alvo == null) {
      JSONArray r = new JSONArray(baixar("https://nominatim.openstreetmap.org/search?format=json&limit=1&countrycodes=br"
          + "&accept-language=pt-BR&viewbox=" + (aqui.getLongitude() - 0.6) + "," + (aqui.getLatitude() + 0.6) + ","
          + (aqui.getLongitude() + 0.6) + "," + (aqui.getLatitude() - 0.6) + "&q=" + URLEncoder.encode(destino, "UTF-8")));
      if (r.length() == 0) return "Não encontrei \"" + destino + "\" no mapa. Tente com o nome da rua ou do bairro.";
      JSONObject o = r.getJSONObject(0);
      alvo = new double[]{o.getDouble("lat"), o.getDouble("lon")};
      String nome = o.optString("display_name", destino);
      nomeAlvo = nome.contains(",") ? nome.substring(0, nome.indexOf(',')) : nome;
    }
    float[] reta = new float[1];
    Location.distanceBetween(aqui.getLatitude(), aqui.getLongitude(), alvo[0], alvo[1], reta);
    if (reta[0] > 1500000) return "Achei um \"" + nomeAlvo + "\" muito longe daqui. Fale o nome com a cidade.";
    double[] rota = rota(aqui.getLatitude(), aqui.getLongitude(), alvo[0], alvo[1], ape);
    double metros = rota[0], segundos = rota[1];
    long chegada = System.currentTimeMillis() + (long) (segundos * 1000);
    String chuva = chuva(alvo[0], alvo[1], chegada);
    String numero = "";
    String nomeContato = "";
    if (!avisar.isEmpty()) {
      String[] ct = contato(c, avisar);
      if (ct == null) return "Não achei \"" + avisar + "\" nos seus contatos. Fale o nome como está salvo, ou peça o copiloto sem o aviso.";
      nomeContato = ct[0];
      numero = ct[1];
    }
    prefs(c).edit().putBoolean("cop_ativo", true).putString("cop_destino", nomeAlvo)
        .putFloat("cop_lat", (float) alvo[0]).putFloat("cop_lon", (float) alvo[1]).putBoolean("cop_ape", ape)
        .putFloat("cop_total", (float) segundos).putFloat("cop_metros", (float) metros)
        .putLong("cop_inicio", System.currentTimeMillis()).putLong("cop_chegada", chegada)
        .putString("cop_numero", numero).putString("cop_contato", nomeContato)
        .putBoolean("cop_metade", false).putBoolean("cop_perto", false).apply();
    Intent maps = new Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + alvo[0] + "," + alvo[1] + "&mode=" + (ape ? "w" : "d")))
        .setPackage("com.google.android.apps.maps").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    try {
      c.startActivity(maps);
    } catch (Exception semMaps) {
      c.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/maps/dir/?api=1&destination=" + alvo[0] + "," + alvo[1]
          + "&travelmode=" + (ape ? "walking" : "driving"))).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
    try {
      Intent s = new Intent(c, Copiloto.class);
      if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(s);
      else c.startService(s);
    } catch (Exception semServico) {
      // sem o acompanhamento: a rota segue no Maps
    }
    String hora = new java.text.SimpleDateFormat("HH:mm", BR).format(new java.util.Date(chegada));
    return "Copiloto ativo. " + nomeAlvo + ": " + distancia(metros) + ", cerca de " + tempo(segundos) + (ape ? " a pé" : "")
        + ". Chegada prevista às " + hora + "." + chuva
        + (nomeContato.isEmpty() ? "" : " Aviso " + nomeContato + " por SMS quando faltarem 5 minutos.");
  }

  private static String falta(Context c) {
    SharedPreferences p = prefs(c);
    Location aqui = local(c);
    if (aqui == null) return "Não consegui pegar a sua localização agora.";
    float[] d = new float[1];
    Location.distanceBetween(aqui.getLatitude(), aqui.getLongitude(), p.getFloat("cop_lat", 0), p.getFloat("cop_lon", 0), d);
    double seg = restante(p, d[0]);
    return "Faltam " + distancia(d[0] * 1.3) + " até " + p.getString("cop_destino", "o destino") + ", uns " + tempo(seg) + ".";
  }

  /** Tempo restante estimado pela velocidade média da rota calculada. */
  private static double restante(SharedPreferences p, float retaMetros) {
    double vel = p.getFloat("cop_metros", 1) / Math.max(60, p.getFloat("cop_total", 60)); // m/s pela rota
    return retaMetros * 1.3 / Math.max(0.8, vel);
  }

  static void parar(Context c) {
    prefs(c).edit().putBoolean("cop_ativo", false).apply();
    c.stopService(new Intent(c, Copiloto.class));
  }

  // ---------- acompanhamento da viagem ----------
  private HandlerThread fio;
  private Handler h;

  @Override
  public IBinder onBind(Intent i) {
    return null;
  }

  @Override
  public int onStartCommand(Intent i, int flags, int id) {
    NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
    nm.createNotificationChannel(new NotificationChannel(CANAL, "Copiloto", NotificationManager.IMPORTANCE_LOW));
    Notification n = new Notification.Builder(this, CANAL)
        .setContentTitle("ULTRON copiloto")
        .setContentText("A caminho de " + prefs(this).getString("cop_destino", "destino"))
        .setSmallIcon(android.R.drawable.ic_menu_directions)
        .setOngoing(true)
        .build();
    try {
      if (Build.VERSION.SDK_INT >= 29) startForeground(6800, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
      else startForeground(6800, n);
    } catch (Exception e) {
      stopSelf();
      return START_NOT_STICKY;
    }
    if (fio == null) {
      fio = new HandlerThread("copiloto");
      fio.start();
      h = new Handler(fio.getLooper());
      h.postDelayed(this::conferir, 30000);
    }
    return START_NOT_STICKY;
  }

  private void conferir() {
    SharedPreferences p = prefs(this);
    if (!p.getBoolean("cop_ativo", false)) {
      stopSelf();
      return;
    }
    long inicio = p.getLong("cop_inicio", 0);
    if (System.currentTimeMillis() - inicio > 5 * 3600000L) { // esquecido ligado
      parar(this);
      return;
    }
    Location aqui = local(this);
    if (aqui != null) {
      float[] d = new float[1];
      Location.distanceBetween(aqui.getLatitude(), aqui.getLongitude(), p.getFloat("cop_lat", 0), p.getFloat("cop_lon", 0), d);
      double seg = restante(p, d[0]);
      String destino = p.getString("cop_destino", "o destino");
      if (d[0] < 120) {
        dizer("Você chegou em " + destino + ".");
        parar(this);
        return;
      }
      if (!p.getBoolean("cop_perto", false) && seg <= 330) {
        p.edit().putBoolean("cop_perto", true).putBoolean("cop_metade", true).apply();
        String numero = p.getString("cop_numero", "");
        String aviso = "";
        if (!numero.isEmpty()) aviso = sms(numero) ? " Avisei " + p.getString("cop_contato", "") + " que você está chegando."
            : " Não consegui mandar o SMS para " + p.getString("cop_contato", "") + ".";
        dizer("Faltam uns 5 minutos para " + destino + "." + aviso);
      } else if (!p.getBoolean("cop_metade", false) && seg < p.getFloat("cop_total", 0) / 2 && p.getFloat("cop_total", 0) > 900) {
        p.edit().putBoolean("cop_metade", true).apply();
        dizer("Metade do caminho. Faltam uns " + tempo(seg) + ".");
      }
    }
    h.postDelayed(this::conferir, 45000);
  }

  private void dizer(String frase) {
    Proativo.notificar(this, 6801, "Copiloto", frase, new Intent(this, MainActivity.class));
    if (!Fantasma.ativo(this)) Proativo.dizer(this, frase, () -> { });
  }

  private boolean sms(String numero) {
    if (checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) return false;
    try {
      SmsManager s = Build.VERSION.SDK_INT >= 31 ? getSystemService(SmsManager.class) : SmsManager.getDefault();
      s.sendTextMessage(numero, null, "Estou chegando, uns 5 minutos.", null, null);
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  @Override
  public void onDestroy() {
    if (fio != null) fio.quitSafely();
    fio = null;
    super.onDestroy();
  }

  // ---------- ajudantes ----------
  private static double[] salvo(Context c, String nome) {
    String atual = prefs(c).getString("lugares", "");
    String n = nome.replaceFirst("^(?:minha |meu )", "");
    for (String linha : atual.split("\n")) {
      String[] p = linha.split("\t");
      if (p.length == 3 && (p[0].equals(nome) || p[0].equals(n))) {
        try {
          return new double[]{Double.parseDouble(p[1]), Double.parseDouble(p[2])};
        } catch (NumberFormatException e) {
          return null;
        }
      }
    }
    return null;
  }

  /** [metros, segundos]. Carro pela OSRM; a pé ou sem internet da rota: estimativa pela linha reta. */
  private static double[] rota(double la1, double lo1, double la2, double lo2, boolean ape) {
    float[] d = new float[1];
    Location.distanceBetween(la1, lo1, la2, lo2, d);
    if (!ape) {
      try {
        JSONObject j = new JSONObject(baixar(String.format(Locale.ROOT,
            "https://router.project-osrm.org/route/v1/driving/%.6f,%.6f;%.6f,%.6f?overview=false", lo1, la1, lo2, la2)));
        JSONObject r = j.getJSONArray("routes").getJSONObject(0);
        // a OSRM não conhece trânsito: +25% para ficar realista na cidade
        return new double[]{r.getDouble("distance"), r.getDouble("duration") * 1.25};
      } catch (Exception semRota) {
        return new double[]{d[0] * 1.35, d[0] * 1.35 / 8.5};
      }
    }
    return new double[]{d[0] * 1.25, d[0] * 1.25 / 1.3};
  }

  private static String chuva(double lat, double lon, long chegada) {
    try {
      JSONObject j = new JSONObject(baixar(String.format(Locale.ROOT,
          "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&hourly=precipitation_probability&timezone=auto&forecast_days=2", lat, lon)));
      JSONArray horas = j.getJSONObject("hourly").getJSONArray("time");
      JSONArray prob = j.getJSONObject("hourly").getJSONArray("precipitation_probability");
      String alvo = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH", Locale.ROOT).format(new java.util.Date(chegada));
      for (int i = 0; i < horas.length(); i++) {
        if (horas.getString(i).startsWith(alvo)) {
          int pc = prob.optInt(i, 0);
          return pc >= 60 ? " Leve guarda-chuva: " + pc + "% de chance de chuva lá na hora que você chegar."
              : pc >= 30 ? " Pode chover lá (" + pc + "%)." : "";
        }
      }
    } catch (Exception ignorado) {
    }
    return "";
  }

  /** [nome, número] do contato mais parecido com o nome falado. */
  private static String[] contato(Context c, String falado) {
    if (c.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null;
    String alvo = Abridor.normalizar(falado);
    String[] melhor = null;
    try (Cursor cur = c.getContentResolver().query(ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
        new String[]{ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER},
        null, null, null)) {
      while (cur != null && cur.moveToNext()) {
        String nome = cur.getString(0), num = cur.getString(1);
        if (nome == null || num == null) continue;
        String n = Abridor.normalizar(nome);
        if (n.equals(alvo)) return new String[]{nome, num};
        if (melhor == null && (n.startsWith(alvo + " ") || n.contains(" " + alvo))) melhor = new String[]{nome, num};
      }
    } catch (Exception ignorado) {
    }
    return melhor;
  }

  private static Location local(Context c) {
    LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
    if (lm == null) return null;
    Location melhor = null;
    try {
      for (String p : lm.getProviders(true)) {
        Location l = lm.getLastKnownLocation(p);
        if (l != null && (melhor == null || l.getTime() > melhor.getTime())) melhor = l;
      }
      if (melhor != null && System.currentTimeMillis() - melhor.getTime() < 40000) return melhor;
      if (Build.VERSION.SDK_INT >= 30) {
        String fonte = lm.isProviderEnabled(LocationManager.GPS_PROVIDER) ? LocationManager.GPS_PROVIDER : LocationManager.NETWORK_PROVIDER;
        CountDownLatch espera = new CountDownLatch(1);
        Location[] nova = new Location[1];
        lm.getCurrentLocation(fonte, null, Runnable::run, l -> {
          nova[0] = l;
          espera.countDown();
        });
        espera.await(15, TimeUnit.SECONDS);
        if (nova[0] != null) return nova[0];
      }
    } catch (Exception ignorado) {
      // sem permissão ou GPS desligado
    }
    return melhor;
  }

  private static String baixar(String endereco) throws Exception {
    HttpURLConnection h = (HttpURLConnection) new URL(endereco).openConnection();
    h.setConnectTimeout(12000);
    h.setReadTimeout(15000);
    h.setRequestProperty("User-Agent", "UltronApp/1.0 (assistente pessoal)");
    try (InputStream is = h.getInputStream()) {
      java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
      byte[] b = new byte[8192];
      int n;
      while ((n = is.read(b)) > 0) bo.write(b, 0, n);
      return bo.toString("UTF-8");
    } finally {
      h.disconnect();
    }
  }

  private static String distancia(double m) {
    return m < 1000 ? Math.round(m / 10) * 10 + " metros" : String.format(BR, "%.1f km", m / 1000).replace(",0 km", " km");
  }

  private static String tempo(double s) {
    long min = Math.max(1, Math.round(s / 60));
    if (min < 60) return min + (min == 1 ? " minuto" : " minutos");
    long hh = min / 60, mm = min % 60;
    return hh + (hh == 1 ? " hora" : " horas") + (mm == 0 ? "" : " e " + mm + " min");
  }
}
