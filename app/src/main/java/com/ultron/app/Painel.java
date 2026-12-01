package com.ultron.app;

import static com.ultron.app.Tela.*;

import android.app.Activity;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;

// A tela inicial do celular no estilo HUD do ULTRON: holograma no centro e painéis em volta.
// Tudo é por voz: tocar no holograma = falar; a barra de baixo abre a conversa para digitar.
public class Painel extends Activity {
  private final Handler ui = new Handler(Looper.getMainLooper());
  private FrameLayout raiz;
  private Medidor data, energia, clima;
  private TextView status, sistema, gastos, noticias, notas;
  private Barra barraMem, barraDisco;
  private boolean deitado;

  @Override
  protected void onCreate(Bundle b) {
    super.onCreate(b);
    getWindow().setStatusBarColor(FUNDO);
    getWindow().setNavigationBarColor(FUNDO);
    montar();
  }

  @Override
  public void onConfigurationChanged(Configuration c) {
    super.onConfigurationChanged(c);
    montar();
  }

  @Override
  protected void onResume() {
    super.onResume();
    EraDeUltron.aplicar(this);
    atualizar(true);
  }

  @Override
  protected void onPause() {
    ui.removeCallbacksAndMessages(null);
    super.onPause();
  }

  @Override
  public void onBackPressed() {
    // é a tela inicial: o voltar não faz nada
  }

  // ---------- montagem ----------
  private void montar() {
    deitado = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    raiz = new FrameLayout(this);
    raiz.setBackground(new Fundo(dp(24)));
    LinearLayout tudo = coluna();
    tudo.setPadding(dp(10), dp(4), dp(10), dp(6));
    tudo.addView(new Regua(this), new LinearLayout.LayoutParams(-1, dp(18)));

    data = new Medidor(this);
    energia = new Medidor(this);
    clima = new Medidor(this);
    Reator holo = new Reator(this);
    holo.setContentDescription("Falar com o ULTRON");
    holo.setOnClickListener(v -> falar());
    holo.setOnLongClickListener(v -> {
      abrirUltron(null);
      return true;
    });

    if (!deitado) {
      LinearLayout topo = linha();
      for (Medidor m : new Medidor[]{data, energia, clima}) topo.addView(m, new LinearLayout.LayoutParams(0, dp(84), 1));
      tudo.addView(topo);
      tudo.addView(titulo());
      tudo.addView(holo, new LinearLayout.LayoutParams(-1, 0, 1));
      LinearLayout paineis = linha();
      paineis.setGravity(Gravity.TOP);
      paineis.addView(painelSistema(), new LinearLayout.LayoutParams(0, dp(150), 1));
      paineis.addView(painelNoticias(), margem(new LinearLayout.LayoutParams(0, dp(150), 1.3f)));
      tudo.addView(paineis);
      tudo.addView(barraBusca(), topo(new LinearLayout.LayoutParams(-1, dp(44))));
    } else {
      LinearLayout meio = linha();
      meio.setGravity(Gravity.TOP);
      LinearLayout esq = coluna();
      LinearLayout med = linha();
      med.addView(data, new LinearLayout.LayoutParams(0, dp(78), 1));
      med.addView(energia, new LinearLayout.LayoutParams(0, dp(78), 1));
      esq.addView(med);
      esq.addView(painelSistema(), topo(new LinearLayout.LayoutParams(-1, 0, 1)));
      LinearLayout centro = coluna();
      centro.addView(titulo());
      centro.addView(holo, new LinearLayout.LayoutParams(-1, 0, 1));
      centro.addView(barraBusca(), new LinearLayout.LayoutParams(-1, dp(34)));
      LinearLayout dir = coluna();
      dir.addView(clima, new LinearLayout.LayoutParams(-1, dp(78)));
      dir.addView(painelNoticias(), topo(new LinearLayout.LayoutParams(-1, 0, 1)));
      meio.addView(esq, new LinearLayout.LayoutParams(0, -1, 1));
      meio.addView(centro, margem(new LinearLayout.LayoutParams(0, -1, 1.25f)));
      meio.addView(dir, margem(new LinearLayout.LayoutParams(0, -1, 1.25f)));
      tudo.addView(meio, new LinearLayout.LayoutParams(-1, 0, 1));
    }
    raiz.addView(tudo, new FrameLayout.LayoutParams(-1, -1));
    setContentView(raiz);
    atualizar(true);
  }

  private View titulo() {
    LinearLayout c = coluna();
    c.setGravity(Gravity.CENTER_HORIZONTAL);
    TextView n = texto("U.L.T.R.O.N", deitado ? 18 : 22, CIANO);
    n.setLetterSpacing(0.35f);
    c.addView(n);
    status = texto("", 10, APAGADO);
    status.setLetterSpacing(0.2f);
    c.addView(status);
    return c;
  }

  private LinearLayout caixaPainel(String nome) {
    LinearLayout c = coluna();
    c.setBackground(caixa(Color.argb(200, 60, 8, 8), BORDA));
    c.setPadding(dp(8), dp(6), dp(8), dp(6));
    TextView t = texto(nome, 10, CIANO);
    t.setLetterSpacing(0.2f);
    c.addView(t);
    return c;
  }

  private View painelSistema() {
    LinearLayout c = caixaPainel("SISTEMA");
    sistema = texto("", 11, TEXTO);
    sistema.setLineSpacing(0, 1.15f);
    c.addView(sistema);
    barraMem = new Barra(this);
    barraDisco = new Barra(this);
    c.addView(barraMem, topo(new LinearLayout.LayoutParams(-1, dp(5))));
    c.addView(barraDisco, topo(new LinearLayout.LayoutParams(-1, dp(5))));
    TextView g = texto("GASTOS DO MÊS", 10, CIANO);
    g.setPadding(0, dp(6), 0, 0);
    c.addView(g);
    gastos = texto("", 15, TEXTO);
    c.addView(gastos);
    c.setOnClickListener(v -> abrirUltron("Como estão minhas finanças?"));
    return c;
  }

  private View painelNoticias() {
    LinearLayout c = caixaPainel("NOTÍCIAS");
    noticias = texto("", 11, CLARO);
    noticias.setLineSpacing(0, 1.1f);
    c.addView(noticias, new LinearLayout.LayoutParams(-1, 0, 1));
    TextView t = texto("ANOTAÇÕES", 10, CIANO);
    c.addView(t);
    notas = texto("", 11, TEXTO);
    notas.setMaxLines(2);
    c.addView(notas);
    c.setOnClickListener(v -> abrirUltron("Quais as notícias de hoje?"));
    return c;
  }

  private View barraBusca() {
    TextView b = texto("  ⌨  DIGITAR UM COMANDO PARA O ULTRON…", 11, APAGADO);
    b.setGravity(Gravity.CENTER_VERTICAL);
    b.setBackground(caixa(Color.argb(200, 60, 8, 8), CIANO));
    b.setOnClickListener(v -> abrirUltron(null));
    return b;
  }

  // ---------- dados ----------
  private void atualizar(boolean tudo) {
    ui.removeCallbacksAndMessages(null);
    if (data == null) return;
    Date agora = new Date();
    Calendar k = Calendar.getInstance();
    data.mostrar(String.valueOf(k.get(Calendar.DAY_OF_MONTH)), new SimpleDateFormat("HH:mm", BR).format(agora),
        new SimpleDateFormat("MMMM", BR).format(agora).toUpperCase(BR), k.get(Calendar.MINUTE) / 60f, CIANO);
    int bat = Hud.bateria(this);
    boolean carregando = Hud.carregando(this);
    energia.mostrar(bat + "%", carregando ? "CARREGANDO" : "ENERGIA", "BATERIA", bat / 100f,
        bat <= 20 && !carregando ? VERMELHO : CIANO);
    status.setText("● ONLINE · " + new SimpleDateFormat("EEE d MMM · HH:mm", BR).format(agora).replace(".", "").toUpperCase(BR));
    int mem = Hud.memoria(this);
    long[] disco = Hud.disco();
    sistema.setText("MEMÓRIA  " + mem + "%\nDISCO  " + disco[0] + "% · " + disco[1] + " GB LIVRES\nREDE  " + Hud.rede(this)
        + "\nLIGADO HÁ  " + Hud.ligadoHa());
    barraMem.fracao(mem / 100f);
    barraDisco.fracao(disco[0] / 100f);
    gastos.setText(Hud.dinheiro(Hud.gastosMes(this)));
    if (tudo) {
      List<String> ns = Hud.notas(this, 2);
      notas.setText(ns.isEmpty() ? "diga: anota…" : String.join("\n", ns));
      Hud.clima(this, c -> clima.mostrar(c[0], c[1], c[2], 0.5f, CIANO));
    }
    // notícias: a cada volta do relógio confere; o Hud só busca de novo se já passaram 15 minutos
    Hud.noticias(lista -> {
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < Math.min(deitado ? 4 : 3, lista.size()); i++) sb.append("› ").append(lista.get(i)).append('\n');
      String hora = Hud.noticiasEm() == 0 ? "" : "⟳ " + new SimpleDateFormat("HH:mm", BR).format(new Date(Hud.noticiasEm()));
      noticias.setText(sb.length() == 0 ? "sem conexão" : sb.append(hora).toString().trim());
    });
    ui.postDelayed(() -> atualizar(false), 10000);
  }

  // ---------- ações ----------
  private void falar() {
    startActivity(new Intent(this, MainActivity.class).setAction(Intent.ACTION_VOICE_COMMAND)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
  }

  private void abrirUltron(String pedido) {
    Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    if (pedido != null) i.putExtra("pedido", pedido);
    startActivity(i);
  }

  // ---------- peças ----------
  private int dp(float v) {
    return Math.round(v * getResources().getDisplayMetrics().density);
  }

  private static int VE() {
    return Color.rgb(179, 38, 30);
  }

  private LinearLayout linha() {
    LinearLayout l = new LinearLayout(this);
    l.setGravity(Gravity.CENTER_VERTICAL);
    return l;
  }

  private LinearLayout coluna() {
    LinearLayout l = new LinearLayout(this);
    l.setOrientation(LinearLayout.VERTICAL);
    return l;
  }

  private LinearLayout.LayoutParams margem(LinearLayout.LayoutParams lp) {
    lp.leftMargin = dp(6);
    return lp;
  }

  private LinearLayout.LayoutParams topo(LinearLayout.LayoutParams lp) {
    lp.topMargin = dp(6);
    return lp;
  }

  private TextView texto(String s, float tamanho, int cor) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextSize(tamanho);
    t.setTextColor(cor);
    t.setTypeface(CONDENSADA);
    return t;
  }

  private GradientDrawable caixa(int cor, int borda) {
    GradientDrawable g = new GradientDrawable();
    g.setColor(cor);
    g.setCornerRadius(dp(4));
    g.setStroke(dp(1), borda);
    return g;
  }

  private GradientDrawable oval(int cor, int borda) {
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.OVAL);
    g.setColor(cor);
    if (borda != 0) g.setStroke(dp(2), borda);
    return g;
  }
}

// ---------- barrinha de medida ----------
class Barra extends View {
  private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
  private float fracao = 0;

  Barra(android.content.Context c) {
    super(c);
  }

  void fracao(float f) {
    fracao = Math.max(0, Math.min(1, f));
    invalidate();
  }

  @Override
  protected void onDraw(Canvas cv) {
    p.setColor(Color.rgb(92, 16, 16));
    cv.drawRect(0, 0, getWidth(), getHeight(), p);
    p.setColor(CIANO);
    cv.drawRect(0, 0, getWidth() * fracao, getHeight(), p);
  }
}
