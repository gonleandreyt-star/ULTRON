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
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// ALERTAS DO AMBIENTE: a cada 30 minutos o ULTRON olha o céu onde você está (Open-Meteo, grátis, sem chave)
// e avisa sozinho: chuva chegando, tempestade, calor ou frio fortes. "Senhor, chuva em 15 minutos."
// Não repete o mesmo aviso por 3 horas. "Liga/desliga os alertas do tempo", "vai chover?".
public class Ambiente {
  private static final String CHECAR = "com.ultron.app.AMBIENTE";
  private static final long INTERVALO = 30 * 60 * 1000L;
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern LIGAR = Pattern.compile(U + "(liga|ativa|desliga|desativa|para|pare)(?:r)? (?:os )?(?:alertas?|avisos?) (?:do tempo|de chuva|do clima|do ambiente)[.!]*$");
  private static final Pattern CHOVER = Pattern.compile("\\b(vai chover|vai cair (?:chuva|agua)|tem chuva vindo|chuva (?:hoje|agora|vindo))\\b");

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static boolean ligado(Context c) {
    return prefs(c).getBoolean("amb_ligado", true);
  }

  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    Matcher m;
    if ((m = LIGAR.matcher(t)).find()) {
      boolean ligar = m.group(1).matches("liga|ativa");
      prefs(c).edit().putBoolean("amb_ligado", ligar).apply();
      agendar(c);
      return ligar ? "Alertas do ambiente ligados. Eu vigio o céu por você, chefe."
          : "Alertas do ambiente desligados. Se molhar, não diga que eu não avisaria.";
    }
    if (CHOVER.matcher(t).find()) {
      String r = foraDaTela(() -> previsao(c), 5000); // internet não pode rodar na thread da tela
      return r != null ? r : "Não consegui olhar o céu agora, chefe. Sem localização ou sem internet.";
    }
    return null;
  }

  // ---------- agenda: a cada ~30 minutos ----------
  static void agendar(Context c) {
    AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
    if (am == null) return;
    PendingIntent p = PendingIntent.getBroadcast(c, 5252, new Intent(c, Checar.class).setAction(CHECAR),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    am.cancel(p);
    if (!ligado(c)) return;
    am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + INTERVALO, INTERVALO, p);
  }

  public static class Checar extends BroadcastReceiver {
    @Override
    public void onReceive(Context contexto, Intent i) {
      final Context c = contexto.getApplicationContext();
      if (!ligado(c)) return;
      final PendingResult fim = goAsync();
      new Thread(() -> {
        try {
          checar(c);
        } catch (Exception ignorado) {
          // sem internet: tenta na próxima
        }
        fim.finish();
      }).start();
    }
  }

  /** Olha a previsão e avisa se algo importante vem aí. */
  static void checar(Context c) throws Exception {
    double[] ll = onde(c);
    if (ll == null) return;
    JSONObject j = new JSONObject(baixar("https://api.open-meteo.com/v1/forecast?timezone=auto"
        + "&latitude=" + ll[0] + "&longitude=" + ll[1]
        + "&current=precipitation,weather_code,apparent_temperature"
        + "&minutely_15=precipitation&forecast_minutely_15=8"
        + "&hourly=weather_code,apparent_temperature,precipitation_probability&forecast_hours=3"));
    String aviso = analisar(j);
    if (aviso == null) return;
    String tipo = aviso.substring(0, aviso.indexOf('|'));
    String texto = aviso.substring(aviso.indexOf('|') + 1);
    SharedPreferences p = prefs(c);
    long ultimo = p.getLong("amb_ultimo_" + tipo, 0);
    if (System.currentTimeMillis() - ultimo < 3 * 3600_000L) return; // já avisou há pouco
    p.edit().putLong("amb_ultimo_" + tipo, System.currentTimeMillis()).apply();
    if (Fantasma.ativo(c)) return;
    Proativo.notificar(c, 5253, "ULTRON: alerta do ambiente", texto, new Intent(c, MainActivity.class));
    Proativo.dizer(c, texto, () -> { });
  }

  /** "tipo|texto" do aviso mais importante, ou null se está tudo calmo. */
  static String analisar(JSONObject j) throws Exception {
    JSONObject agora = j.getJSONObject("current");
    boolean chovendo = agora.optDouble("precipitation", 0) > 0.1 || ehChuva(agora.optInt("weather_code"));
    JSONObject h = j.optJSONObject("hourly");
    // tempestade nas próximas horas
    if (h != null) {
      JSONArray cod = h.getJSONArray("weather_code");
      for (int i = 0; i < cod.length(); i++) {
        if (cod.getInt(i) >= 95) {
          return "tempestade|Chefe, tempestade com raios prevista " + (i == 0 ? "para agora" : "nas próximas " + (i + 1) + " horas")
              + " onde você está. Se puder, fique em lugar fechado e tire os aparelhos da tomada.";
        }
      }
    }
    // chuva chegando (de 15 em 15 minutos)
    JSONObject m = j.optJSONObject("minutely_15");
    if (!chovendo && m != null) {
      JSONArray chuva = m.getJSONArray("precipitation");
      for (int i = 1; i < chuva.length(); i++) {
        if (chuva.optDouble(i, 0) >= 0.2) {
          int min = i * 15;
          String forte = chuva.optDouble(i, 0) >= 2 ? "Chuva forte" : "Chuva";
          return "chuva|Senhor, " + forte.toLowerCase(Locale.ROOT) + " chegando em uns " + min
              + " minutos onde você está. Se for sair, leve guarda-chuva.";
        }
      }
    }
    // calor ou frio fortes
    double sensacao = agora.optDouble("apparent_temperature", 25);
    if (sensacao >= 36) {
      return "calor|Chefe, sensação térmica de " + Math.round(sensacao) + " graus. Beba água e evite sol forte agora.";
    }
    if (sensacao <= 8) {
      return "frio|Chefe, sensação térmica de " + Math.round(sensacao) + " graus. Leve um casaco se for sair.";
    }
    return null;
  }

  /** Resposta para "vai chover?". */
  /** Roda algo de internet numa thread separada e espera a resposta (no máximo "ms"). */
  static String foraDaTela(java.util.concurrent.Callable<String> tarefa, long ms) {
    java.util.concurrent.FutureTask<String> f = new java.util.concurrent.FutureTask<>(tarefa);
    new Thread(f).start();
    try {
      return f.get(ms, java.util.concurrent.TimeUnit.MILLISECONDS);
    } catch (Exception e) {
      f.cancel(true);
      return null;
    }
  }

  static String previsao(Context c) {
    try {
      double[] ll = onde(c);
      if (ll == null) return null;
      JSONObject j = new JSONObject(baixar("https://api.open-meteo.com/v1/forecast?timezone=auto"
          + "&latitude=" + ll[0] + "&longitude=" + ll[1]
          + "&current=precipitation,weather_code,apparent_temperature"
          + "&minutely_15=precipitation&forecast_minutely_15=8"
          + "&hourly=weather_code,apparent_temperature,precipitation_probability&forecast_hours=12"));
      JSONObject agora = j.getJSONObject("current");
      if (agora.optDouble("precipitation", 0) > 0.1 || ehChuva(agora.optInt("weather_code")))
        return "Já está chovendo aí, chefe. Olhe pela janela, eu espero.";
      String a = analisar(j);
      if (a != null && (a.startsWith("chuva|") || a.startsWith("tempestade|"))) return a.substring(a.indexOf('|') + 1);
      JSONArray prob = j.getJSONObject("hourly").getJSONArray("precipitation_probability");
      int max = 0, hora = -1;
      for (int i = 0; i < prob.length(); i++) {
        if (prob.optInt(i) > max) {
          max = prob.optInt(i);
          hora = i;
        }
      }
      if (max >= 50) return "Nas próximas horas, chance de " + max + "% de chuva, mais ou menos daqui a " + hora + " horas. Leve guarda-chuva por precaução.";
      return "Sem chuva à vista nas próximas 12 horas, chefe. Chance máxima de " + max + "%.";
    } catch (Exception e) {
      return null;
    }
  }

  private static boolean ehChuva(int codigo) {
    return (codigo >= 51 && codigo <= 67) || (codigo >= 80 && codigo <= 82) || codigo >= 95;
  }

  /** Latitude e longitude: a última localização do celular, senão a cidade que o chefe disse. */
  static double[] onde(Context c) {
    if (c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        || c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
      try {
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        Location melhor = null;
        for (String prov : lm.getProviders(true)) {
          Location l = lm.getLastKnownLocation(prov);
          if (l != null && (melhor == null || l.getTime() > melhor.getTime())) melhor = l;
        }
        if (melhor != null && System.currentTimeMillis() - melhor.getTime() < 6 * 3600_000L) {
          prefs(c).edit().putString("amb_ll", melhor.getLatitude() + "," + melhor.getLongitude()).apply();
          return new double[]{melhor.getLatitude(), melhor.getLongitude()};
        }
      } catch (SecurityException ignorado) {
        // sem permissão
      }
    }
    String cidade = prefs(c).getString("cidade", null);
    if (cidade != null) {
      String guardado = prefs(c).getString("amb_cidade_ll", "");
      if (guardado.startsWith(cidade + "|")) {
        String[] p = guardado.substring(cidade.length() + 1).split(",");
        return new double[]{Double.parseDouble(p[0]), Double.parseDouble(p[1])};
      }
      try {
        JSONObject l = new JSONObject(baixar("https://geocoding-api.open-meteo.com/v1/search?count=1&language=pt&format=json&name="
            + URLEncoder.encode(cidade, "UTF-8"))).getJSONArray("results").getJSONObject(0);
        double la = l.getDouble("latitude"), lo = l.getDouble("longitude");
        prefs(c).edit().putString("amb_cidade_ll", cidade + "|" + la + "," + lo).apply();
        return new double[]{la, lo};
      } catch (Exception ignorado) {
        // sem internet
      }
    }
    String ll = prefs(c).getString("amb_ll", "");
    if (!ll.isEmpty()) {
      String[] p = ll.split(",");
      return new double[]{Double.parseDouble(p[0]), Double.parseDouble(p[1])};
    }
    return null;
  }

  static String baixar(String endereco) throws Exception {
    HttpURLConnection h = (HttpURLConnection) new URL(endereco).openConnection();
    h.setConnectTimeout(10000);
    h.setReadTimeout(15000);
    try (BufferedReader r = new BufferedReader(new InputStreamReader(h.getInputStream(), StandardCharsets.UTF_8))) {
      StringBuilder sb = new StringBuilder();
      String l;
      while ((l = r.readLine()) != null) sb.append(l);
      return sb.toString();
    }
  }
}
