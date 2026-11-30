package com.ultron.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.List;

// Controle de apps: o ULTRON lê a tela de qualquer app e toca, digita, rola e usa os botões do sistema.
// Funciona pelo serviço de Acessibilidade do Android (o chefe liga uma vez em Configurações > Acessibilidade).
// O Gemini vê a tela como uma lista numerada ("[3] botão Enviar") e manda tocar ou digitar pelo número.
public class Controle extends AccessibilityService {
  private static volatile Controle ativo;
  private static final List<AccessibilityNodeInfo> itens = new ArrayList<>();
  private static final int MAX_ITENS = 150;
  private static final int MAX_TEXTO = 6000;

  @Override
  protected void onServiceConnected() {
    super.onServiceConnected();
    ativo = this;
  }

  @Override
  public void onAccessibilityEvent(AccessibilityEvent e) {
    // não precisa reagir a eventos: a tela é lida só quando o cérebro pede
  }

  @Override
  public void onInterrupt() {
  }

  @Override
  public boolean onUnbind(Intent i) {
    ativo = null;
    return super.onUnbind(i);
  }

  @Override
  public void onDestroy() {
    ativo = null;
    super.onDestroy();
  }

  static boolean ligado() {
    return ativo != null;
  }

  /** Abre as configurações de Acessibilidade e devolve o aviso para o cérebro repassar ao chefe. */
  static String pedirPermissao(Context c) {
    try {
      Intent i = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
      i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      c.startActivity(i);
    } catch (Exception ignorado) {
      // sem tela de configurações
    }
    return "O controle de apps está desligado. Abri as configurações de Acessibilidade: o chefe precisa ligar "
        + "'ULTRON - controle de apps' (em Apps baixados ou Serviços instalados). Avise o chefe e pare aqui.";
  }

  // ---------- ler a tela ----------
  static String verTela() {
    Controle s = ativo;
    if (s == null) return null;
    esperar(700); // dá tempo da tela terminar de mudar
    AccessibilityNodeInfo raiz = null;
    for (int t = 0; t < 4 && raiz == null; t++) {
      raiz = s.getRootInActiveWindow();
      if (raiz == null) esperar(400);
    }
    if (raiz == null) return "Não consegui ler a tela agora.";
    StringBuilder sb = new StringBuilder();
    synchronized (itens) {
      itens.clear();
      sb.append("App na tela: ").append(nomeApp(s, raiz.getPackageName())).append('\n');
      percorrer(raiz, sb, 0);
      if (itens.isEmpty()) sb.append("(nada legível: pode ser vídeo, jogo ou tela protegida)\n");
    }
    String r = sb.toString();
    return r.length() > MAX_TEXTO ? r.substring(0, MAX_TEXTO) + "\n(tela cortada; role para ver mais)" : r;
  }

  private static void percorrer(AccessibilityNodeInfo n, StringBuilder sb, int prof) {
    if (n == null || prof > 40 || itens.size() >= MAX_ITENS || !n.isVisibleToUser()) return;
    String texto = limpar(n.getText());
    String desc = limpar(n.getContentDescription());
    String dica = Build.VERSION.SDK_INT >= 26 ? limpar(n.getHintText()) : "";
    boolean edita = n.isEditable();
    boolean clica = n.isClickable() || n.isLongClickable();
    boolean rola = n.isScrollable();
    String rotulo = !texto.isEmpty() ? texto : !desc.isEmpty() ? desc : dica;
    if (n.isPassword()) rotulo = "(senha)";
    if (!rotulo.isEmpty() || edita || rola) {
      String tipo = edita ? "campo de texto" : n.isCheckable() ? "chave" : clica ? "botão" : rola ? "lista rolável" : "texto";
      sb.append('[').append(itens.size()).append("] ").append(tipo);
      if (!rotulo.isEmpty()) sb.append(" \"").append(rotulo).append('"');
      if (edita && !dica.isEmpty() && !dica.equals(rotulo)) sb.append(" (dica: ").append(dica).append(')');
      if (n.isCheckable()) sb.append(n.isChecked() ? " (ligado)" : " (desligado)");
      if (!n.isEnabled()) sb.append(" (desativado)");
      sb.append('\n');
      itens.add(n);
    }
    for (int i = 0; i < n.getChildCount(); i++) percorrer(n.getChild(i), sb, prof + 1);
  }

  private static AccessibilityNodeInfo pegar(int numero) {
    synchronized (itens) {
      return numero >= 0 && numero < itens.size() ? itens.get(numero) : null;
    }
  }

  // ---------- agir ----------
  static String tocar(int numero, boolean segurar) {
    Controle s = ativo;
    if (s == null) return null;
    AccessibilityNodeInfo n = pegar(numero);
    if (n == null) return "O item [" + numero + "] não existe. Veja a tela de novo.\n" + verTela();
    int acao = segurar ? AccessibilityNodeInfo.ACTION_LONG_CLICK : AccessibilityNodeInfo.ACTION_CLICK;
    AccessibilityNodeInfo alvo = n;
    while (alvo != null && !(segurar ? alvo.isLongClickable() : alvo.isClickable())) alvo = alvo.getParent();
    boolean ok = alvo != null && alvo.performAction(acao);
    if (!ok) ok = toqueNaTela(s, n, segurar); // alguns apps só aceitam toque de "dedo"
    return (ok ? "Toquei em [" + numero + "]." : "Não consegui tocar em [" + numero + "].") + "\nTela agora:\n" + verTela();
  }

  static String digitar(int numero, String texto) {
    Controle s = ativo;
    if (s == null) return null;
    AccessibilityNodeInfo n = pegar(numero);
    if (n == null || !n.isEditable()) {
      AccessibilityNodeInfo raiz = s.getRootInActiveWindow();
      n = raiz == null ? null : raiz.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
    }
    if (n == null) return "Não achei campo de texto para digitar. Toque no campo primeiro.\n" + verTela();
    Bundle b = new Bundle();
    b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, texto);
    boolean ok = n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
    if (!ok) {
      n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
      esperar(300);
      ok = n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
    }
    return (ok ? "Texto digitado." : "Não consegui digitar nesse campo.") + "\nTela agora:\n" + verTela();
  }

  static String rolar(String direcao) {
    Controle s = ativo;
    if (s == null) return null;
    String d = Abridor.normalizar(direcao);
    boolean frente = d.startsWith("baixo") || d.startsWith("direita") || d.startsWith("frente");
    AccessibilityNodeInfo lista = maiorRolavel(s.getRootInActiveWindow());
    boolean ok = lista != null && lista.performAction(frente
        ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
    if (!ok) ok = arrastar(s, d);
    return (ok ? "Rolei para " + direcao + "." : "Não deu para rolar.") + "\nTela agora:\n" + verTela();
  }

  static String botao(String qual) {
    Controle s = ativo;
    if (s == null) return null;
    String q = Abridor.normalizar(qual);
    int acao;
    if (q.startsWith("volt")) acao = GLOBAL_ACTION_BACK;
    else if (q.startsWith("inic") || q.startsWith("home")) acao = GLOBAL_ACTION_HOME;
    else if (q.startsWith("recent")) acao = GLOBAL_ACTION_RECENTS;
    else if (q.startsWith("notific")) acao = GLOBAL_ACTION_NOTIFICATIONS;
    else if (q.contains("rapid")) acao = GLOBAL_ACTION_QUICK_SETTINGS;
    else if (q.startsWith("bloque") && Build.VERSION.SDK_INT >= 28) acao = GLOBAL_ACTION_LOCK_SCREEN;
    else return "Botão desconhecido. Use: voltar, inicio, recentes, notificacoes ou configuracoes_rapidas.";
    boolean ok = s.performGlobalAction(acao);
    return (ok ? "Feito." : "O Android recusou.") + "\nTela agora:\n" + verTela();
  }

  // ---------- ajudantes ----------
  private static AccessibilityNodeInfo maiorRolavel(AccessibilityNodeInfo n) {
    if (n == null) return null;
    AccessibilityNodeInfo melhor = n.isScrollable() && n.isVisibleToUser() ? n : null;
    for (int i = 0; i < n.getChildCount(); i++) {
      AccessibilityNodeInfo f = maiorRolavel(n.getChild(i));
      if (f != null && (melhor == null || area(f) > area(melhor))) melhor = f;
    }
    return melhor;
  }

  private static long area(AccessibilityNodeInfo n) {
    Rect r = new Rect();
    n.getBoundsInScreen(r);
    return (long) r.width() * r.height();
  }

  private static boolean toqueNaTela(Controle s, AccessibilityNodeInfo n, boolean segurar) {
    Rect r = new Rect();
    n.getBoundsInScreen(r);
    Path p = new Path();
    p.moveTo(r.centerX(), r.centerY());
    return gesto(s, p, segurar ? 900 : 80);
  }

  private static boolean arrastar(Controle s, String d) {
    DisplayMetrics m = s.getResources().getDisplayMetrics();
    float x = m.widthPixels / 2f, y = m.heightPixels / 2f;
    float dx = 0, dy = 0;
    if (d.startsWith("baixo")) dy = -m.heightPixels * 0.3f;
    else if (d.startsWith("cima")) dy = m.heightPixels * 0.3f;
    else if (d.startsWith("direita")) dx = -m.widthPixels * 0.35f;
    else dx = m.widthPixels * 0.35f;
    Path p = new Path();
    p.moveTo(x - dx, y - dy);
    p.lineTo(x + dx, y + dy);
    return gesto(s, p, 350);
  }

  private static boolean gesto(Controle s, Path p, long duracao) {
    try {
      GestureDescription g = new GestureDescription.Builder()
          .addStroke(new GestureDescription.StrokeDescription(p, 0, duracao)).build();
      boolean ok = s.dispatchGesture(g, null, null);
      esperar(duracao + 200);
      return ok;
    } catch (Exception e) {
      return false;
    }
  }

  private static String nomeApp(Context c, CharSequence pacote) {
    if (pacote == null) return "desconhecido";
    try {
      PackageManager pm = c.getPackageManager();
      return pm.getApplicationLabel(pm.getApplicationInfo(pacote.toString(), 0)).toString();
    } catch (Exception e) {
      return pacote.toString();
    }
  }

  private static String limpar(CharSequence cs) {
    if (cs == null) return "";
    String t = cs.toString().replace('\n', ' ').replace('"', '\'').trim();
    return t.length() > 120 ? t.substring(0, 120) + "…" : t;
  }

  private static void esperar(long ms) {
    try {
      Thread.sleep(ms);
    } catch (InterruptedException ignorado) {
      Thread.currentThread().interrupt();
    }
  }
}
