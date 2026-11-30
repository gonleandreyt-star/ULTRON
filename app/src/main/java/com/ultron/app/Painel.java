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
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;

// A tela inicial do celular no estilo HUD do ULTRON: holograma no centro, painéis em volta e atalhos.
// Em pé ou deitado, cada parte no seu lugar.
public class Painel extends Activity {
  private final Handler ui = new Handler(Looper.getMainLooper());
  private FrameLayout raiz;
  private View gaveta;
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
    atualizar(true);
  }

  @Override
  protected void onPause() {
    ui.removeCallbacksAndMessages(null);
    super.onPause();
  }

  @Override
  public void onBackPressed() {
    fecharGaveta(); // é a tela inicial: o voltar só fecha a gaveta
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
      tudo.addView(barraBusca(), topo(new LinearLayout.LayoutParams(-1, dp(40))));
      tudo.addView(doca(new int[]{-2, -1, -3}), topo(new LinearLayout.LayoutParams(-1, dp(62))));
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
      tudo.addView(doca(new int[]{-2, -1, -3}), topo(new LinearLayout.LayoutParams(-1, dp(56))));
    }
    raiz.addView(tudo, new FrameLayout.LayoutParams(-1, -1));
    gaveta = null;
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
    TextView b = texto("  ⌕  PESQUISAR OU FALAR COM O ULTRON…", 11, APAGADO);
    b.setGravity(Gravity.CENTER_VERTICAL);
    b.setBackground(caixa(Color.argb(200, 60, 8, 8), CIANO));
    b.setOnClickListener(v -> abrirUltron(null));
    return b;
  }

  // -1 = falar (centro), -2 = gaveta com todos os apps, -3 = conversa com o ULTRON
  private View doca(int[] itens) {
    LinearLayout l = linha();
    for (int n : itens) {
      FrameLayout f = new FrameLayout(this);
      int tam = n == -1 ? (deitado ? 52 : 60) : (deitado ? 44 : 48);
      f.setBackground(oval(Color.argb(200, 60, 8, 8), n == -1 ? CIANO : VE()));
      TextView t = texto(n == -1 ? "FALAR" : n == -2 ? "APPS" : "CONVERSA", n == -1 ? 11 : 8, n == -1 ? TEXTO : CLARO);
      t.setGravity(Gravity.CENTER);
      f.addView(t, new FrameLayout.LayoutParams(-1, -1));
      f.setOnClickListener(v -> {
        if (n == -1) falar();
        else if (n == -2) abrirGaveta();
        else abrirUltron(null);
      });
      LinearLayout cel = linha();
      cel.setGravity(Gravity.CENTER);
      cel.addView(f, new LinearLayout.LayoutParams(dp(tam), dp(tam)));
      l.addView(cel, new LinearLayout.LayoutParams(0, -1, 1));
    }
    return l;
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
      Hud.noticias(lista -> {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(deitado ? 4 : 3, lista.size()); i++) sb.append("› ").append(lista.get(i)).append('\n');
        noticias.setText(sb.length() == 0 ? "sem conexão" : sb.toString().trim());
      });
    }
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

  private void abrirGaveta() {
    if (gaveta != null) return;
    LinearLayout g = coluna();
    g.setBackgroundColor(Color.argb(245, 40, 4, 4));
    g.setPadding(dp(14), dp(14), dp(14), dp(8));
    LinearLayout topo = linha();
    TextView t = texto("TODOS OS APPS", 14, CIANO);
    t.setLetterSpacing(0.25f);
    topo.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
    TextView x = texto("✕", 22, TEXTO);
    x.setPadding(dp(12), 0, dp(4), 0);
    x.setOnClickListener(v -> fecharGaveta());
    topo.addView(x);
    g.addView(topo);
    EditText busca = new EditText(this);
    busca.setHint("Buscar app");
    busca.setHintTextColor(APAGADO);
    busca.setTextColor(TEXTO);
    busca.setSingleLine(true);
    busca.setBackground(caixa(PAINEL, BORDA));
    busca.setPadding(dp(12), 0, dp(12), 0);
    g.addView(busca, topo(new LinearLayout.LayoutParams(-1, dp(42))));
    ScrollView rol = new ScrollView(this);
    LinearLayout lista = coluna();
    rol.addView(lista);
    g.addView(rol, topo(new LinearLayout.LayoutParams(-1, 0, 1)));
    List<Hud.App> apps = Hud.apps(this);
    for (Hud.App a : apps) {
      LinearLayout l = linha();
      l.setPadding(0, dp(6), 0, dp(6));
      ImageView i = new ImageView(this);
      i.setImageDrawable(Hud.icone(this, a.pacote));
      l.addView(i, new LinearLayout.LayoutParams(dp(34), dp(34)));
      TextView n = texto(a.nome, 15, TEXTO);
      n.setPadding(dp(12), 0, 0, 0);
      l.addView(n, new LinearLayout.LayoutParams(0, -2, 1));
      l.setTag(a.nome.toLowerCase(BR));
      l.setOnClickListener(v -> {
        fecharGaveta();
        Hud.abrir(this, a.pacote);
      });
      lista.addView(l);
    }
    busca.addTextChangedListener(new TextWatcher() {
      public void beforeTextChanged(CharSequence s, int a, int b, int c) {
      }

      public void onTextChanged(CharSequence s, int a, int b, int c) {
      }

      public void afterTextChanged(Editable e) {
        String f = e.toString().toLowerCase(BR).trim();
        for (int i = 0; i < lista.getChildCount(); i++) {
          View v = lista.getChildAt(i);
          v.setVisibility(f.isEmpty() || String.valueOf(v.getTag()).contains(f) ? View.VISIBLE : View.GONE);
        }
      }
    });
    gaveta = g;
    raiz.addView(g, new FrameLayout.LayoutParams(-1, -1));
  }

  private void fecharGaveta() {
    if (gaveta == null) return;
    raiz.removeView(gaveta);
    gaveta = null;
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
