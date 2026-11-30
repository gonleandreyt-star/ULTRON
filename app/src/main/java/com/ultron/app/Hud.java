package com.ultron.app;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.Drawable;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.BatteryManager;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.os.SystemClock;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

// Dados do painel HUD: sistema, gastos, anotações, notícias, clima e apps. Tudo sem gastar o Gemini.
public class Hud {
  private static final Locale BR = new Locale("pt", "BR");
  private static final Handler UI = new Handler(Looper.getMainLooper());

  interface Pronto<T> {
    void com(T valor);
  }

  // ---------- sistema ----------
  static int bateria(Context c) {
    BatteryManager bm = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
    return bm == null ? 0 : bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
  }

  static boolean carregando(Context c) {
    BatteryManager bm = (BatteryManager) c.getSystemService(Context.BATTERY_SERVICE);
    return bm != null && bm.isCharging();
  }

  /** Memória em uso, de 0 a 100. */
  static int memoria(Context c) {
    try {
      ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
      ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
      am.getMemoryInfo(mi);
      return (int) (100 - mi.availMem * 100 / Math.max(1, mi.totalMem));
    } catch (Exception e) {
      return 0;
    }
  }

  /** Armazenamento: {usado de 0 a 100, livre em GB}. */
  static long[] disco() {
    try {
      StatFs s = new StatFs(Environment.getDataDirectory().getPath());
      long total = s.getTotalBytes(), livre = s.getAvailableBytes();
      return new long[]{100 - livre * 100 / Math.max(1, total), livre / 1_000_000_000L};
    } catch (Exception e) {
      return new long[]{0, 0};
    }
  }

  static String rede(Context c) {
    try {
      ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
      NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
      if (nc == null) return "SEM REDE";
      if (nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return "WI-FI";
      if (nc.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) return "DADOS MÓVEIS";
      return "CONECTADO";
    } catch (Exception e) {
      return "--";
    }
  }

  static String ligadoHa() {
    long min = SystemClock.elapsedRealtime() / 60000;
    return min >= 1440 ? (min / 1440) + "D " + (min % 1440 / 60) + "H" : (min / 60) + "H " + (min % 60) + "MIN";
  }

  // ---------- gastos do mês (das notificações dos bancos, anotadas pelo Financas) ----------
  static long gastosMes(Context c) {
    Calendar k = Calendar.getInstance();
    k.set(Calendar.DAY_OF_MONTH, 1);
    k.set(Calendar.HOUR_OF_DAY, 0);
    k.set(Calendar.MINUTE, 0);
    k.set(Calendar.SECOND, 0);
    long inicio = k.getTimeInMillis(), soma = 0;
    String tudo = c.getSharedPreferences("jarvis", Context.MODE_PRIVATE).getString("financas", "");
    for (String linha : tudo.split("\n")) {
      String[] p = linha.split("\t");
      try {
        if (p.length >= 3 && p[1].equals("-") && Long.parseLong(p[0]) >= inicio) soma += Long.parseLong(p[2]);
      } catch (NumberFormatException ignorado) {
        // linha estranha
      }
    }
    return soma;
  }

  static String dinheiro(long centavos) {
    return NumberFormat.getCurrencyInstance(BR).format(centavos / 100.0).replace(' ', ' ');
  }

  // ---------- anotações ----------
  static List<String> notas(Context c, int quantas) {
    List<String> r = new ArrayList<>();
    String lista = c.getSharedPreferences("notas", Context.MODE_PRIVATE).getString("lista", "");
    if (lista.isEmpty()) return r;
    String[] linhas = lista.split("\n");
    for (int i = linhas.length - 1; i >= 0 && r.size() < quantas; i--) {
      int barra = linhas[i].indexOf(" | ");
      r.add(barra >= 0 ? linhas[i].substring(barra + 3) : linhas[i]);
    }
    return r;
  }

  // ---------- notícias (renovadas a cada 15 minutos) ----------
  private static List<String> noticias = new ArrayList<>();
  private static long noticiasEm = 0;
  private static boolean buscando = false; // evita duas buscas ao mesmo tempo

  /** Hora da última busca de notícias (0 = nunca). */
  static long noticiasEm() {
    return noticiasEm;
  }

  static void noticias(Pronto<List<String>> pronto) {
    if (buscando || (System.currentTimeMillis() - noticiasEm < 15 * 60000L && !noticias.isEmpty())) {
      pronto.com(noticias);
      return;
    }
    buscando = true;
    new Thread(() -> {
      try {
        List<String> n = Informacoes.manchetes(baixar("https://news.google.com/rss?hl=pt-BR&gl=BR&ceid=BR:pt-419"), 6);
        if (!n.isEmpty()) {
          noticias = n;
          noticiasEm = System.currentTimeMillis();
        }
      } catch (Exception ignorado) {
        // sem internet: mostra o que tinha
      }
      UI.post(() -> {
        buscando = false;
        pronto.com(noticias);
      });
    }).start();
  }

  // ---------- clima (guardado por 30 minutos): {temperatura, céu, cidade} ----------
  private static String[] clima;
  private static long climaEm = 0;

  static void clima(Context c, Pronto<String[]> pronto) {
    String cidade = c.getSharedPreferences("jarvis", Context.MODE_PRIVATE).getString("cidade", null);
    if (cidade == null) {
      pronto.com(new String[]{"--°", "DIGA SUA CIDADE", "CLIMA"});
      return;
    }
    if (clima != null && System.currentTimeMillis() - climaEm < 30 * 60000L) {
      pronto.com(clima);
      return;
    }
    new Thread(() -> {
      try {
        JSONObject l = new JSONObject(baixar("https://geocoding-api.open-meteo.com/v1/search?count=1&language=pt&format=json&name="
            + URLEncoder.encode(cidade, "UTF-8"))).getJSONArray("results").getJSONObject(0);
        JSONObject a = new JSONObject(baixar("https://api.open-meteo.com/v1/forecast?timezone=auto&current=temperature_2m,weather_code"
            + "&latitude=" + l.getDouble("latitude") + "&longitude=" + l.getDouble("longitude"))).getJSONObject("current");
        clima = new String[]{Math.round(a.getDouble("temperature_2m")) + "°", ceu(a.getInt("weather_code")),
            l.optString("name", cidade).toUpperCase(BR)};
        climaEm = System.currentTimeMillis();
      } catch (Exception e) {
        if (clima == null) clima = new String[]{"--°", "SEM CONEXÃO", "CLIMA"};
      }
      final String[] r = clima;
      UI.post(() -> pronto.com(r));
    }).start();
  }

  private static String ceu(int c) {
    if (c == 0) return "CÉU LIMPO";
    if (c == 1) return "POUCAS NUVENS";
    if (c <= 3) return "NUBLADO";
    if (c == 45 || c == 48) return "NEBLINA";
    if (c >= 51 && c <= 57) return "GAROA";
    if (c >= 95) return "TROVOADAS";
    return "CHUVA";
  }

  private static String baixar(String endereco) throws Exception {
    HttpURLConnection h = (HttpURLConnection) new URL(endereco).openConnection();
    h.setConnectTimeout(10000);
    h.setReadTimeout(15000);
    StringBuilder sb = new StringBuilder();
    try (BufferedReader br = new BufferedReader(new InputStreamReader(h.getInputStream(), StandardCharsets.UTF_8))) {
      String linha;
      while ((linha = br.readLine()) != null) sb.append(linha);
    } finally {
      h.disconnect();
    }
    return sb.toString();
  }

  // ---------- apps ----------
  static class App {
    final String nome, pacote;

    App(String nome, String pacote) {
      this.nome = nome;
      this.pacote = pacote;
    }
  }

  /** Todos os apps que aparecem na gaveta, em ordem alfabética. */
  static List<App> apps(Context c) {
    PackageManager pm = c.getPackageManager();
    Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
    List<App> r = new ArrayList<>();
    for (ResolveInfo ri : pm.queryIntentActivities(i, 0)) {
      String pac = ri.activityInfo.packageName;
      if (pac.equals(c.getPackageName())) continue;
      boolean repetido = false;
      for (App a : r) repetido |= a.pacote.equals(pac);
      if (!repetido) r.add(new App(String.valueOf(ri.loadLabel(pm)), pac));
    }
    Collator col = Collator.getInstance(BR);
    Collections.sort(r, (x, y) -> col.compare(x.nome, y.nome));
    return r;
  }

  static Drawable icone(Context c, String pacote) {
    try {
      return c.getPackageManager().getApplicationIcon(pacote);
    } catch (Exception e) {
      return null;
    }
  }

  static String nome(Context c, String pacote) {
    try {
      PackageManager pm = c.getPackageManager();
      return String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pacote, 0)));
    } catch (Exception e) {
      return null;
    }
  }

  static boolean abrir(Context c, String pacote) {
    Intent i = pacote == null ? null : c.getPackageManager().getLaunchIntentForPackage(pacote);
    if (i == null) return false;
    c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    return true;
  }

  // atalhos: 0 a 5 = lista com bolinhas; 6 a 11 = botões redondos
  private static final String[][] PADRAO = {
      {"com.whatsapp", "com.whatsapp.w4b"}, {"com.instagram.android"}, {"com.spotify.music"},
      {"com.google.android.youtube"}, {"com.google.android.gm"}, {"com.google.android.apps.maps"},
      {"com.google.android.dialer", "com.android.contacts", "com.android.dialer"}, {"com.whatsapp", "com.google.android.apps.messaging"},
      {"com.android.camera", "com.google.android.GoogleCamera", "com.android.camera2"},
      {"com.android.chrome", "com.mi.globalbrowser"}, {"com.google.android.apps.photos", "com.miui.gallery"},
      {"com.android.settings"}};

  static int atalhos() {
    return PADRAO.length;
  }

  private static SharedPreferences painel(Context c) {
    return c.getSharedPreferences("painel", Context.MODE_PRIVATE);
  }

  static String atalho(Context c, int n) {
    String salvo = painel(c).getString("atalho" + n, null);
    if (salvo != null && nome(c, salvo) != null) return salvo;
    for (String p : PADRAO[n]) if (nome(c, p) != null) return p;
    return null;
  }

  static void salvarAtalho(Context c, int n, String pacote) {
    painel(c).edit().putString("atalho" + n, pacote).apply();
  }
}
