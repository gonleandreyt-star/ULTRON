package com.ultron.app;

import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.AlarmClock;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

// A cara do ULTRON: painel HUD, holograma animado, atalhos e conversa
public class Tela {
  static final int CIANO = Color.parseColor("#4FD8FF"), AZUL = Color.parseColor("#1D9FD6"),
      FUNDO = Color.parseColor("#030912"), PAINEL = Color.parseColor("#0A1626"), BORDA = Color.parseColor("#1B3A57"),
      TEXTO = Color.parseColor("#E6F6FF"), APAGADO = Color.parseColor("#6F93AA"), VERMELHO = Color.parseColor("#FF5A4F"),
      BOBINA = Color.parseColor("#0E2A44"), USUARIO = Color.parseColor("#12324D"), CLARO = Color.parseColor("#BFF1FF");
  static final Typeface CONDENSADA = Typeface.create("sans-serif-condensed", Typeface.BOLD);
  static final Locale BR = new Locale("pt", "BR");

  final LinearLayout raiz;
  final Reator reator;
  final EditText campo;
  private final MainActivity a;
  private final LinearLayout conversa;
  private final ScrollView rolagem;
  private final TextView status;
  private final Medidor relogio, bateria, clima;
  private final Handler ui = new Handler(Looper.getMainLooper());
  private boolean lanterna = false;
  private long climaEm = 0;

  Tela(MainActivity a) {
    this.a = a;
    raiz = new LinearLayout(a);
    raiz.setOrientation(LinearLayout.VERTICAL);
    raiz.setBackground(new Fundo(dp(24)));
    raiz.setPadding(dp(14), dp(6), dp(14), dp(10));
    raiz.addView(new Regua(a), new LinearLayout.LayoutParams(-1, dp(16)));

    LinearLayout topo = linha();
    LinearLayout nomes = new LinearLayout(a);
    nomes.setOrientation(LinearLayout.VERTICAL);
    TextView nome = texto("J.A.R.V.I.S.", 24, TEXTO);
    nome.setLetterSpacing(0.12f);
    nome.setMaxLines(1);
    nomes.addView(nome);
    TextView sub = texto("● SISTEMA ONLINE", 10, CIANO);
    sub.setLetterSpacing(0.3f);
    nomes.addView(sub);
    topo.addView(nomes, new LinearLayout.LayoutParams(0, -2, 1));
    topo.addView(icone("⌂", v -> a.startActivity(new Intent(a, Painel.class))));
    topo.addView(icone("↺", v -> a.novaConversa()));
    topo.addView(icone("⚙", v -> a.pedirChave()));
    raiz.addView(topo);

    LinearLayout hud = linha();
    hud.setPadding(0, dp(6), 0, 0);
    relogio = new Medidor(a);
    bateria = new Medidor(a);
    clima = new Medidor(a);
    for (Medidor m : new Medidor[]{relogio, bateria, clima}) hud.addView(m, new LinearLayout.LayoutParams(0, dp(96), 1));
    raiz.addView(hud);

    reator = new Reator(a);
    reator.setOnClickListener(v -> a.ouvir());
    reator.setContentDescription("Falar com o JARVIS");
    LinearLayout.LayoutParams lr = new LinearLayout.LayoutParams(dp(220), dp(220));
    lr.gravity = Gravity.CENTER_HORIZONTAL;
    raiz.addView(reator, lr);

    status = texto("", 12, CIANO);
    status.setLetterSpacing(0.15f);
    status.setGravity(Gravity.CENTER);
    status.setPadding(0, dp(2), 0, dp(8));
    raiz.addView(status);

    LinearLayout atalhos = linha();
    atalhos.addView(atalho("🔦", "LANTERNA", v -> {
      lanterna = !lanterna;
      a.enviar(lanterna ? "Liga a lanterna" : "Desliga a lanterna");
    }));
    atalhos.addView(atalho("⛅", "CLIMA", v -> a.enviar("Como está o tempo?")));
    atalhos.addView(atalho("📰", "NOTÍCIAS", v -> a.enviar("Quais as notícias de hoje?")));
    atalhos.addView(atalho("⏰", "ALARMES", v -> abrir(new Intent(AlarmClock.ACTION_SHOW_ALARMS))));
    atalhos.addView(atalho("📝", "NOTAS", v -> a.enviar("Lê minhas anotações")));
    raiz.addView(atalhos);

    LinearLayout painel = new LinearLayout(a);
    painel.setOrientation(LinearLayout.VERTICAL);
    painel.setBackground(caixa(Color.argb(150, 10, 22, 38), 12, BORDA));
    painel.setPadding(dp(12), dp(8), dp(12), dp(8));
    TextView titulo = texto("REGISTRO DE CONVERSA", 10, APAGADO);
    titulo.setLetterSpacing(0.25f);
    painel.addView(titulo);
    rolagem = new ScrollView(a);
    conversa = new LinearLayout(a);
    conversa.setOrientation(LinearLayout.VERTICAL);
    rolagem.addView(conversa);
    painel.addView(rolagem, new LinearLayout.LayoutParams(-1, 0, 1));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, 1);
    lp.topMargin = dp(10);
    raiz.addView(painel, lp);

    LinearLayout barra = linha();
    barra.setPadding(0, dp(10), 0, 0);
    campo = new EditText(a);
    campo.setHint("Digite um comando…");
    campo.setHintTextColor(APAGADO);
    campo.setTextColor(TEXTO);
    campo.setTextSize(16);
    campo.setSingleLine(true);
    campo.setImeOptions(EditorInfo.IME_ACTION_SEND);
    campo.setPadding(dp(18), 0, dp(18), 0);
    campo.setBackground(caixa(PAINEL, 24, BORDA));
    campo.setOnEditorActionListener((v, acao, ev) -> {
      a.enviarCampo();
      return true;
    });
    barra.addView(campo, new LinearLayout.LayoutParams(0, dp(48), 1));
    TextView enviar = texto("➤", 20, FUNDO);
    enviar.setGravity(Gravity.CENTER);
    enviar.setBackground(oval(CIANO, 0));
    enviar.setOnClickListener(v -> a.enviarCampo());
    LinearLayout.LayoutParams le = new LinearLayout.LayoutParams(dp(48), dp(48));
    le.leftMargin = dp(8);
    barra.addView(enviar, le);
    raiz.addView(barra);

    tique();
  }

  // ---------- usado pela tela principal ----------
  void balao(String texto, boolean usuario, boolean erro) {
    TextView tv = new TextView(a);
    if (usuario) {
      tv.setText(texto);
    } else {
      SpannableString s = new SpannableString("JARVIS\n" + texto);
      s.setSpan(new ForegroundColorSpan(erro ? VERMELHO : CIANO), 0, 6, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      s.setSpan(new RelativeSizeSpan(0.7f), 0, 6, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
      tv.setText(s);
    }
    tv.setTextColor(TEXTO);
    tv.setTextSize(15);
    tv.setMaxWidth(dp(280));
    tv.setPadding(dp(12), dp(8), dp(12), dp(8));
    tv.setBackground(caixa(usuario ? USUARIO : PAINEL, 12, usuario ? 0 : (erro ? VERMELHO : BORDA)));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
    lp.gravity = usuario ? Gravity.END : Gravity.START;
    lp.topMargin = dp(6);
    conversa.addView(tv, lp);
    rolagem.post(() -> rolagem.fullScroll(View.FOCUS_DOWN));
  }

  void status(String t) {
    status.setText(t.toUpperCase(BR));
  }

  void limpar() {
    conversa.removeAllViews();
  }

  // ---------- painel: hora, bateria e clima ----------
  private void tique() {
    if (a.isFinishing()) return;
    Date agora = new Date();
    relogio.mostrar(new SimpleDateFormat("HH:mm", BR).format(agora),
        new SimpleDateFormat("EEE d MMM", BR).format(agora).replace(".", "").toUpperCase(BR), "HORA",
        Calendar.getInstance().get(Calendar.MINUTE) / 60f, CIANO);
    BatteryManager bm = (BatteryManager) a.getSystemService(Context.BATTERY_SERVICE);
    if (bm != null) {
      int n = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
      boolean carregando = bm.isCharging();
      bateria.mostrar(n + "%", carregando ? "CARREGANDO" : "ENERGIA", "BATERIA", n / 100f,
          n <= 20 && !carregando ? VERMELHO : CIANO);
    }
    atualizarClima(false);
    ui.postDelayed(this::tique, 15000);
  }

  void atualizarClima(boolean forcar) {
    long agora = System.currentTimeMillis();
    if (!forcar && agora - climaEm < 30 * 60000L) return;
    climaEm = agora;
    String cidade = a.getSharedPreferences("jarvis", Context.MODE_PRIVATE).getString("cidade", null);
    if (cidade == null) {
      clima.mostrar("--°", "DIGA SUA CIDADE", "CLIMA", 0, APAGADO);
      return;
    }
    new Thread(() -> {
      try {
        JSONObject l = new JSONObject(baixar("https://geocoding-api.open-meteo.com/v1/search?count=1&language=pt&format=json&name="
            + URLEncoder.encode(cidade, "UTF-8"))).getJSONArray("results").getJSONObject(0);
        JSONObject c = new JSONObject(baixar("https://api.open-meteo.com/v1/forecast?timezone=auto&current=temperature_2m,weather_code"
            + "&latitude=" + l.getDouble("latitude") + "&longitude=" + l.getDouble("longitude"))).getJSONObject("current");
        long t = Math.round(c.getDouble("temperature_2m"));
        String ceu = ceu(c.getInt("weather_code"));
        String nome = l.optString("name", cidade).toUpperCase(BR);
        ui.post(() -> clima.mostrar(t + "°", ceu, nome, Math.max(0f, Math.min(1f, (t + 10) / 50f)), CIANO));
      } catch (Exception e) {
        climaEm = System.currentTimeMillis() - 25 * 60000L; // tenta de novo em 5 minutos
        ui.post(() -> clima.mostrar("--°", "SEM CONEXÃO", "CLIMA", 0, APAGADO));
      }
    }).start();
  }

  private static String ceu(int c) {
    if (c == 0) return "CÉU LIMPO";
    if (c == 1) return "POUCAS NUVENS";
    if (c <= 3) return "NUBLADO";
    if (c == 45 || c == 48) return "NEBLINA";
    if (c >= 51 && c <= 57) return "GAROA";
    if ((c >= 71 && c <= 77) || c == 85 || c == 86) return "NEVE";
    if (c >= 95) return "TROVOADAS";
    return "CHUVA";
  }

  private static String baixar(String endereco) throws Exception {
    HttpURLConnection c = (HttpURLConnection) new URL(endereco).openConnection();
    c.setConnectTimeout(10000);
    c.setReadTimeout(15000);
    StringBuilder sb = new StringBuilder();
    try (BufferedReader br = new BufferedReader(new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8))) {
      String linha;
      while ((linha = br.readLine()) != null) sb.append(linha);
    } finally {
      c.disconnect();
    }
    return sb.toString();
  }

  // ---------- peças ----------
  int dp(float v) {
    return Math.round(v * a.getResources().getDisplayMetrics().density);
  }

  private LinearLayout linha() {
    LinearLayout l = new LinearLayout(a);
    l.setGravity(Gravity.CENTER_VERTICAL);
    return l;
  }

  private TextView texto(String s, float tamanho, int cor) {
    TextView t = new TextView(a);
    t.setText(s);
    t.setTextSize(tamanho);
    t.setTextColor(cor);
    t.setTypeface(CONDENSADA);
    return t;
  }

  private GradientDrawable caixa(int cor, int raio, int borda) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(cor);
    g.setCornerRadius(dp(raio));
    if (borda != 0) g.setStroke(dp(1), borda);
    return g;
  }

  private GradientDrawable oval(int cor, int borda) {
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.OVAL);
    g.setColor(cor);
    if (borda != 0) g.setStroke(dp(1.5f), borda);
    return g;
  }

  private TextView icone(String s, View.OnClickListener acao) {
    TextView t = texto(s, 20, CIANO);
    t.setGravity(Gravity.CENTER);
    t.setBackground(oval(Color.TRANSPARENT, BORDA));
    t.setOnClickListener(acao);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(42), dp(42));
    lp.leftMargin = dp(8);
    t.setLayoutParams(lp);
    return t;
  }

  private LinearLayout atalho(String simbolo, String nome, View.OnClickListener acao) {
    LinearLayout c = new LinearLayout(a);
    c.setOrientation(LinearLayout.VERTICAL);
    c.setGravity(Gravity.CENTER_HORIZONTAL);
    TextView i = texto(simbolo, 20, TEXTO);
    i.setGravity(Gravity.CENTER);
    i.setBackground(oval(Color.argb(120, 10, 22, 38), CIANO));
    c.addView(i, new LinearLayout.LayoutParams(dp(50), dp(50)));
    TextView n = texto(nome, 9, APAGADO);
    n.setLetterSpacing(0.1f);
    n.setPadding(0, dp(4), 0, 0);
    c.addView(n);
    c.setOnClickListener(acao);
    c.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
    return c;
  }

  private void abrir(Intent i) {
    try {
      i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      a.startActivity(i);
    } catch (Exception e) {
      balao("Não encontrei o app de relógio, senhor.", false, true);
    }
  }
}
