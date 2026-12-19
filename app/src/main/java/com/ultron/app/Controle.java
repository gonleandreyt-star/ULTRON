package com.ultron.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Controle de apps: o ULTRON lê a tela de qualquer app (texto + print), toca, digita, rola,
// usa os botões do sistema e mexe no painel rápido (Wi-Fi, Bluetooth, dados...).
// Funciona pelo serviço de Acessibilidade do Android (o chefe liga uma vez em Configurações > Acessibilidade).
public class Controle extends AccessibilityService {
  private static volatile Controle ativo;
  private static volatile long ultimoEvento;
  private static volatile String imagem; // último print (JPEG em base64) esperando ir para o Gemini
  private static final List<AccessibilityNodeInfo> itens = new ArrayList<>();
  private static final int MAX_ITENS = 150;
  private static final int MAX_TEXTO = 6000;
  private static final int MAX_ACOES = 10;

  private static final Pattern DIGITAR = Pattern.compile(
      "^(?:digitar|digita|digite|escrever|escreve|escreva)\\s*(?:(\\d+)\\s*:)?\\s*:?\\s*(.*)$",
      Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
  private static final Pattern PONTO = Pattern.compile("^(?:tocar no ponto|tocar ponto|tocar_ponto|ponto)\\s*(\\d{1,4})\\s*[,; x]\\s*(\\d{1,4})$");
  private static final Pattern SEGUNDOS = Pattern.compile("(\\d+(?:[.,]\\d+)?)");

  @Override
  protected void onServiceConnected() {
    super.onServiceConnected();
    ativo = this;
    Lembrador.iniciar(this);
    Sono.iniciar(this); // percebe quando você dorme (tela apagada à noite)
  }

  @Override
  public void onAccessibilityEvent(AccessibilityEvent e) {
    ultimoEvento = SystemClock.uptimeMillis(); // usado para saber quando a tela parou de mudar
    Rotina.evento(this, e); // aprende a que horas você abre cada app
    Bloqueio.evento(this, e); // fecha app bloqueado por voz
    if (Demonstracao.gravando) Demonstracao.evento(this, e);
    else RespostaAuto.observar(this, e); // aprende o jeito do chefe escrever lendo o WhatsApp aberto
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

  /** O print mais recente, para o Agente mandar ao Gemini (só uma vez). */
  static String tirarImagem() {
    String i = imagem;
    imagem = null;
    return i;
  }

  // ---------- ler a tela ----------
  static String verTela(boolean comImagem) {
    Controle s = ativo;
    if (s == null) return null;
    esperarCalma();
    AccessibilityNodeInfo raiz = null;
    for (int t = 0; t < 4 && raiz == null; t++) {
      raiz = s.getRootInActiveWindow();
      if (raiz == null) esperar(300);
    }
    if (raiz == null) return "Não consegui ler a tela agora.";
    StringBuilder sb = new StringBuilder();
    synchronized (itens) {
      itens.clear();
      sb.append("App na tela: ").append(nomeApp(s, raiz.getPackageName())).append('\n');
      percorrer(raiz, sb, 0);
      if (itens.isEmpty()) sb.append("(nenhum texto legível: veja o print)\n");
    }
    String r = sb.toString();
    if (r.length() > MAX_TEXTO) r = r.substring(0, MAX_TEXTO) + "\n(tela cortada; role para ver mais)";
    if (comImagem) {
      imagem = print(s);
      r += imagem != null
          ? "\n(Print da tela anexado. Para tocar em algo sem texto, use 'ponto X Y' com X e Y de 0 a 1000 na imagem.)"
          : "\n(O print não saiu: tela protegida ou Android antigo. Use só os textos.)";
    }
    return r;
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
      if (n.isFocused() && edita) sb.append(" (selecionado)");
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

  // ---------- print da tela (Android 11+) ----------
  private static String print(Controle s) {
    if (Build.VERSION.SDK_INT < 30) return null;
    try {
      final ScreenshotResult[] res = {null};
      final CountDownLatch pronto = new CountDownLatch(1);
      s.takeScreenshot(Display.DEFAULT_DISPLAY, s.getMainExecutor(), new TakeScreenshotCallback() {
        @Override
        public void onSuccess(ScreenshotResult r) {
          res[0] = r;
          pronto.countDown();
        }

        @Override
        public void onFailure(int erro) {
          pronto.countDown();
        }
      });
      if (!pronto.await(3, TimeUnit.SECONDS) || res[0] == null) return null;
      HardwareBuffer hb = res[0].getHardwareBuffer();
      Bitmap hw = Bitmap.wrapHardwareBuffer(hb, res[0].getColorSpace());
      if (hw == null) {
        hb.close();
        return null;
      }
      Bitmap sw = hw.copy(Bitmap.Config.ARGB_8888, false);
      hw.recycle();
      hb.close();
      int largura = 480; // pequeno: o Gemini enxerga bem e gasta pouco
      int altura = Math.round(sw.getHeight() * (largura / (float) sw.getWidth()));
      Bitmap peq = Bitmap.createScaledBitmap(sw, largura, altura, true);
      sw.recycle();
      ByteArrayOutputStream out = new ByteArrayOutputStream();
      peq.compress(Bitmap.CompressFormat.JPEG, 60, out);
      peq.recycle();
      return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    } catch (Exception e) {
      return null;
    }
  }

  // ---------- agir: várias ações de uma vez ----------
  /** Executa uma lista de ações em sequência e devolve o que aconteceu e a tela final. */
  static String agir(JSONArray acoes) {
    Controle s = ativo;
    if (s == null) return null;
    List<String> log = new ArrayList<>();
    for (int i = 0; acoes != null && i < acoes.length() && i < MAX_ACOES; i++) {
      String a = acoes.optString(i).trim();
      if (a.isEmpty()) continue;
      String r;
      try {
        r = umaAcao(s, a);
      } catch (Exception e) {
        r = "FALHOU: " + e.getMessage();
      }
      log.add(a + " -> " + r);
      if (r.startsWith("FALHOU")) {
        log.add("(parei aqui; as próximas ações não foram feitas)");
        break;
      }
      esperarCalma();
    }
    if (log.isEmpty()) return "Nenhuma ação recebida.";
    return String.join("\n", log) + "\n\nTela agora:\n" + verTela(false);
  }

  private static String umaAcao(Controle s, String a) {
    String t = Abridor.normalizar(a).replace("\"", "").replace("'", "");
    Matcher m;
    if ((m = DIGITAR.matcher(a)).find()) {
      int num = m.group(1) == null ? -1 : Integer.parseInt(m.group(1));
      return digitar(s, num, tirarAspas(m.group(2)));
    }
    if ((m = PONTO.matcher(t)).find()) {
      return ponto(s, Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), false);
    }
    if (t.matches("^(tocar|toca|toque|clicar|clica|segurar|segura|segure)\\s+.+")) {
      boolean segurar = t.startsWith("segur");
      String alvo = tirarAspas(a.substring(a.indexOf(' ') + 1).trim());
      AccessibilityNodeInfo n = null;
      if (alvo.matches("\\[?\\d+\\]?")) n = pegar(Integer.parseInt(alvo.replaceAll("\\D", "")));
      if (n == null) n = acharPorNome(s, alvo);
      if (n == null) return "FALHOU: não achei '" + alvo + "' na tela";
      return clicar(s, n, segurar) ? "ok" : "FALHOU: o app não aceitou o toque";
    }
    if (t.startsWith("rolar") || t.startsWith("rola")) {
      String d = t.replaceFirst("^rola(r)?\\s*(para|pra)?\\s*(a |o )?", "").trim();
      return rolar(s, d.isEmpty() ? "baixo" : d);
    }
    if (t.matches("^(enter|confirmar teclado|enviar teclado|ok do teclado|pesquisar no teclado)$")) {
      return enter(s);
    }
    if (t.startsWith("esperar") || t.startsWith("espera") || t.startsWith("aguardar")) {
      Matcher n = SEGUNDOS.matcher(t);
      double seg = n.find() ? Double.parseDouble(n.group(1).replace(',', '.')) : 1;
      esperar((long) (Math.min(seg, 5) * 1000));
      return "ok";
    }
    String global = botaoGlobal(s, t);
    if (global != null) return global;
    return "FALHOU: ação não entendida. Use tocar, segurar, digitar, ponto, rolar, enter, esperar, voltar, inicio, "
        + "recentes, notificacoes ou configuracoes rapidas";
  }

  private static String digitar(Controle s, int numero, String texto) {
    AccessibilityNodeInfo n = pegar(numero);
    if (n == null || !n.isEditable()) {
      AccessibilityNodeInfo raiz = s.getRootInActiveWindow();
      n = raiz == null ? null : raiz.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
      if (n == null || !n.isEditable()) n = primeiroCampo(raiz);
    }
    if (n == null) return "FALHOU: não achei campo de texto; toque no campo primeiro";
    Bundle b = new Bundle();
    b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, texto);
    boolean ok = n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
    if (!ok) {
      n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
      esperar(300);
      ok = n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
    }
    return ok ? "ok" : "FALHOU: o campo não aceitou o texto";
  }

  private static String enter(Controle s) {
    if (Build.VERSION.SDK_INT < 30) return "FALHOU: o Android deste celular não tem enter por acessibilidade; toque no botão";
    AccessibilityNodeInfo raiz = s.getRootInActiveWindow();
    AccessibilityNodeInfo n = raiz == null ? null : raiz.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
    if (n == null) return "FALHOU: nenhum campo selecionado";
    return n.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId())
        ? "ok" : "FALHOU: o teclado não aceitou; toque no botão de enviar/pesquisar";
  }

  private static String ponto(Controle s, int x, int y, boolean segurar) {
    int[] tam = tamanhoTela(s);
    Path p = new Path();
    p.moveTo(tam[0] * Math.min(x, 1000) / 1000f, tam[1] * Math.min(y, 1000) / 1000f);
    return gesto(s, p, segurar ? 900 : 80) ? "ok" : "FALHOU: o toque não foi aceito";
  }

  private static String rolar(Controle s, String d) {
    boolean frente = d.startsWith("baixo") || d.startsWith("direita") || d.startsWith("frente");
    AccessibilityNodeInfo lista = maiorRolavel(s.getRootInActiveWindow());
    boolean ok = lista != null && lista.performAction(frente
        ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
    if (!ok) ok = arrastar(s, d);
    return ok ? "ok" : "FALHOU: não deu para rolar";
  }

  private static String botaoGlobal(Controle s, String q) {
    int acao;
    if (q.startsWith("volt")) acao = GLOBAL_ACTION_BACK;
    else if (q.startsWith("inicio") || q.startsWith("home") || q.startsWith("tela inicial")) acao = GLOBAL_ACTION_HOME;
    else if (q.startsWith("recent")) acao = GLOBAL_ACTION_RECENTS;
    else if (q.startsWith("notific")) acao = GLOBAL_ACTION_NOTIFICATIONS;
    else if (q.contains("rapid")) acao = GLOBAL_ACTION_QUICK_SETTINGS;
    else if (q.startsWith("bloque") && Build.VERSION.SDK_INT >= 28) acao = GLOBAL_ACTION_LOCK_SCREEN;
    else return null;
    return s.performGlobalAction(acao) ? "ok" : "FALHOU: o Android recusou";
  }

  // ---------- painel rápido: Wi-Fi, Bluetooth, dados, avião... ----------
  /**
   * Liga/desliga um botão do painel rápido. ligar = null alterna.
   * Devolve null se o controle de apps estiver desligado.
   */
  static String bloco(String[] nomes, Boolean ligar, String falado) {
    Controle s = ativo;
    if (s == null) return null;
    s.performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS);
    esperar(500);
    esperarCalma();
    AccessibilityNodeInfo n = acharBloco(s, nomes);
    if (n == null) { // em alguns celulares a primeira puxada abre só metade do painel
      s.performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS);
      esperar(400);
      esperarCalma();
      n = acharBloco(s, nomes);
    }
    if (n == null) return "Não achei o botão de " + falado + " no painel rápido. O painel ficou aberto: use ver_tela.";
    Boolean antes = estado(n);
    if (ligar != null && antes != null && antes.equals(ligar)) {
      fechar(s);
      return falado + " já estava " + (ligar ? "ligado." : "desligado.");
    }
    boolean ok = clicar(s, n, false);
    esperar(400);
    esperarCalma();
    if (!ok) {
      fechar(s);
      return "O painel não aceitou o toque em " + falado + ".";
    }
    AccessibilityNodeInfo depois = acharBloco(s, nomes);
    if (depois == null) {
      // o painel sumiu: abriu uma janela de confirmação ou uma tela de configurações
      return "Toquei em " + falado + " e abriu outra janela. Use ver_tela para ver e confirmar.";
    }
    Boolean agora = estado(depois);
    fechar(s);
    if (agora == null) return "Toquei em " + falado + ", mas não consegui confirmar se ficou ligado ou desligado.";
    return falado + (agora ? " ligado." : " desligado.");
  }

  private static AccessibilityNodeInfo acharBloco(Controle s, String[] nomes) {
    AccessibilityNodeInfo melhor = null;
    int nota = 0;
    for (AccessibilityNodeInfo raiz : raizes(s)) {
      List<AccessibilityNodeInfo> todos = new ArrayList<>();
      juntar(raiz, todos, 0);
      for (AccessibilityNodeInfo n : todos) {
        String rot = chave(limpar(n.getText()) + " " + limpar(n.getContentDescription()));
        for (String nome : nomes) {
          int v = rot.equals(nome) ? 3 : rot.startsWith(nome) ? 2 : (" " + rot + " ").contains(" " + nome + " ") ? 1 : 0;
          if (v > nota) {
            nota = v;
            melhor = n;
          }
        }
      }
    }
    return melhor;
  }

  private static Boolean estado(AccessibilityNodeInfo n) {
    AccessibilityNodeInfo t = n;
    while (t != null && !t.isClickable()) t = t.getParent();
    if (t == null) t = n;
    if (t.isCheckable()) return t.isChecked();
    String extra = Build.VERSION.SDK_INT >= 30 && t.getStateDescription() != null ? t.getStateDescription().toString() : "";
    String tudo = " " + Abridor.normalizar(textoTodo(t, 0) + " " + extra) + " ";
    if (tudo.matches(".*\\b(desativad\\w*|desligad\\w*|off|inativ\\w*|desconectad\\w*)\\b.*")) return false;
    if (tudo.matches(".*\\b(ativad\\w*|ligad\\w*|on|conectad\\w*)\\b.*")) return true;
    return null;
  }

  private static void fechar(Controle s) {
    for (int i = 0; i < 2; i++) {
      AccessibilityNodeInfo r = s.getRootInActiveWindow();
      if (r == null || !"com.android.systemui".contentEquals(String.valueOf(r.getPackageName()))) return;
      s.performGlobalAction(GLOBAL_ACTION_BACK);
      esperar(350);
    }
  }

  // ---------- aprender por demonstração (Demonstracao.java) ----------
  /** Liga ou desliga os eventos de toque e digitação: só ficam ligados enquanto grava, para não pesar. */
  static boolean gravarEventos(boolean ligar) {
    Controle s = ativo;
    if (s == null) return false;
    try {
      AccessibilityServiceInfo info = s.getServiceInfo();
      int extras = AccessibilityEvent.TYPE_VIEW_CLICKED | AccessibilityEvent.TYPE_VIEW_LONG_CLICKED
          | AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED;
      if (ligar) info.eventTypes |= extras;
      else info.eventTypes &= ~extras;
      s.setServiceInfo(info);
      return true;
    } catch (Exception e) {
      return false;
    }
  }

  /** Ação do sistema: 1 = voltar, 2 = início, 4 = abrir a aba de notificações. */
  static boolean acaoGlobal(int acao) {
    Controle s = ativo;
    return s != null && s.performGlobalAction(acao);
  }

  static void irParaInicio() {
    Controle s = ativo;
    if (s != null) s.performGlobalAction(GLOBAL_ACTION_HOME);
  }

  /** O pacote do app que está na frente agora (null se não souber). */
  static String appNaFrente() {
    Controle s = ativo;
    if (s == null) return null;
    AccessibilityNodeInfo r = s.getRootInActiveWindow();
    return r == null || r.getPackageName() == null ? null : r.getPackageName().toString();
  }

  /** Repete um passo gravado (tocar, segurar ou digitar). Devolve null se deu certo, ou o motivo da falha. */
  static String repetir(JSONObject p, long limiteMs) {
    Controle s = ativo;
    if (s == null) return "o controle de apps está desligado";
    String tipo = p.optString("tipo");
    boolean digitar = tipo.equals("digitar");
    long comeco = SystemClock.uptimeMillis();
    int rolagens = 0;
    while (SystemClock.uptimeMillis() - comeco < limiteMs) {
      AccessibilityNodeInfo n = acharGravado(s, p, digitar);
      if (n != null) {
        if (digitar) {
          Bundle b = new Bundle();
          b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, p.optString("texto"));
          if (!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) {
            n.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            esperar(250);
            if (!n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b)) return "o campo não aceitou o texto";
          }
        } else if (!clicar(s, n, tipo.equals("segurar"))) {
          return "o app não aceitou o toque em " + rotulo(p);
        }
        esperarCalma();
        return null;
      }
      esperar(200);
      // não apareceu: depois de 1,5 s procura rolando a tela (3 para baixo, depois 3 para cima)
      if (SystemClock.uptimeMillis() - comeco > 1500 && rolagens < 6) {
        rolarAlgo(s, rolagens < 3);
        rolagens++;
        esperarCalma();
      }
    }
    // último recurso, só para toques sem nome nenhum: o mesmo ponto da tela
    if (!digitar && p.has("x") && p.optString("id").isEmpty() && p.optString("texto").isEmpty()
        && p.optString("desc").isEmpty()) {
      int[] tam = tamanhoTela(s);
      Path caminho = new Path();
      caminho.moveTo((float) (tam[0] * p.optDouble("x")), (float) (tam[1] * p.optDouble("y")));
      if (gesto(s, caminho, tipo.equals("segurar") ? 900 : 80)) {
        esperarCalma();
        return null;
      }
    }
    return "não achei " + rotulo(p) + " na tela";
  }

  private static String rotulo(JSONObject p) {
    String r = !p.optString("texto").isEmpty() && !p.optString("tipo").equals("digitar") ? p.optString("texto")
        : !p.optString("desc").isEmpty() ? p.optString("desc") : !p.optString("dica").isEmpty() ? p.optString("dica")
        : p.optString("id").replaceFirst("^.*:id/", "");
    return r.isEmpty() ? "o botão" : "'" + r + "'";
  }

  private static AccessibilityNodeInfo acharGravado(Controle s, JSONObject p, boolean digitar) {
    String id = p.optString("id");
    String texto = digitar ? "" : chave(p.optString("texto"));
    String desc = chave(p.optString("desc"));
    String dica = chave(p.optString("dica"));
    AccessibilityNodeInfo melhor = null;
    int nota = 0;
    AccessibilityNodeInfo raiz = s.getRootInActiveWindow();
    if (raiz == null) return null;
    List<AccessibilityNodeInfo> todos = new ArrayList<>();
    juntar(raiz, todos, 0);
    for (AccessibilityNodeInfo n : todos) {
      if (digitar && !n.isEditable()) continue;
      String nid = n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName();
      String nt = chave(limpar(n.getText()));
      String nd = chave(limpar(n.getContentDescription()));
      int v = 0;
      boolean temNome = !texto.isEmpty() || !desc.isEmpty();
      boolean nomeBate = (!texto.isEmpty() && (texto.equals(nt) || texto.equals(nd)))
          || (!desc.isEmpty() && (desc.equals(nd) || desc.equals(nt)));
      if (temNome && !nomeBate) continue; // o nome tem que bater: evita tocar no lugar errado
      if (nomeBate) v += 3;
      if (!id.isEmpty() && id.equals(nid)) v += 4;
      else if (!id.isEmpty() && !temNome && !digitar) continue;
      if (digitar) {
        String nh = Build.VERSION.SDK_INT >= 26 ? chave(limpar(n.getHintText())) : "";
        if (!dica.isEmpty() && dica.equals(nh)) v += 3;
        if (n.isFocused()) v += 1;
        if (v == 0 && (!id.isEmpty() || !dica.isEmpty())) continue;
        v += 1;
      }
      if (v > nota) {
        nota = v;
        melhor = n;
      }
    }
    return melhor;
  }

  private static boolean rolarAlgo(Controle s, boolean paraBaixo) {
    AccessibilityNodeInfo raiz = s.getRootInActiveWindow();
    if (raiz == null) return false;
    List<AccessibilityNodeInfo> todos = new ArrayList<>();
    juntar(raiz, todos, 0);
    for (AccessibilityNodeInfo n : todos) {
      if (n.isScrollable() && n.performAction(paraBaixo ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
          : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) return true;
    }
    return false;
  }

  // ---------- ajudantes ----------
  private static List<AccessibilityNodeInfo> raizes(Controle s) {
    List<AccessibilityNodeInfo> rs = new ArrayList<>();
    AccessibilityNodeInfo ativa = s.getRootInActiveWindow();
    if (ativa != null) rs.add(ativa);
    try {
      for (AccessibilityWindowInfo w : s.getWindows()) {
        AccessibilityNodeInfo r = w.getRoot();
        if (r != null && !r.equals(ativa)) rs.add(r);
      }
    } catch (Exception ignorado) {
      // só a janela ativa
    }
    return rs;
  }

  private static void juntar(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> lista, int prof) {
    if (n == null || prof > 40 || lista.size() > 600) return;
    if (n.isVisibleToUser()) lista.add(n);
    for (int i = 0; i < n.getChildCount(); i++) juntar(n.getChild(i), lista, prof + 1);
  }

  /** Acha um item pelo texto: igual > começa com > contém. Prefere o que dá para tocar. */
  private static AccessibilityNodeInfo acharPorNome(Controle s, String nome) {
    String alvo = chave(nome);
    if (alvo.isEmpty()) return null;
    AccessibilityNodeInfo melhor = null;
    double nota = 0;
    for (AccessibilityNodeInfo raiz : raizes(s)) {
      List<AccessibilityNodeInfo> todos = new ArrayList<>();
      juntar(raiz, todos, 0);
      for (AccessibilityNodeInfo n : todos) {
        String rot = chave(limpar(n.getText()));
        String desc = chave(limpar(n.getContentDescription()));
        double v = 0;
        for (String r : new String[]{rot, desc}) {
          if (r.isEmpty()) continue;
          if (r.equals(alvo)) v = Math.max(v, 3);
          else if (r.startsWith(alvo)) v = Math.max(v, 2);
          else if (r.contains(alvo)) v = Math.max(v, 1);
        }
        if (v > 0 && (n.isClickable() || n.isEditable())) v += 0.5;
        if (v > nota) {
          nota = v;
          melhor = n;
        }
      }
      if (nota >= 3) break; // achou na janela da frente
    }
    return melhor;
  }

  private static boolean clicar(Controle s, AccessibilityNodeInfo n, boolean segurar) {
    int acao = segurar ? AccessibilityNodeInfo.ACTION_LONG_CLICK : AccessibilityNodeInfo.ACTION_CLICK;
    AccessibilityNodeInfo alvo = n;
    while (alvo != null && !(segurar ? alvo.isLongClickable() : alvo.isClickable())) alvo = alvo.getParent();
    if (alvo != null && alvo.performAction(acao)) return true;
    Rect r = new Rect(); // alguns apps só aceitam toque de "dedo"
    n.getBoundsInScreen(r);
    Path p = new Path();
    p.moveTo(r.centerX(), r.centerY());
    return gesto(s, p, segurar ? 900 : 80);
  }

  private static AccessibilityNodeInfo primeiroCampo(AccessibilityNodeInfo n) {
    if (n == null) return null;
    if (n.isEditable() && n.isVisibleToUser()) return n;
    for (int i = 0; i < n.getChildCount(); i++) {
      AccessibilityNodeInfo f = primeiroCampo(n.getChild(i));
      if (f != null) return f;
    }
    return null;
  }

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

  private static int[] tamanhoTela(Controle s) {
    if (Build.VERSION.SDK_INT >= 30) {
      WindowManager wm = s.getSystemService(WindowManager.class);
      Rect b = wm.getMaximumWindowMetrics().getBounds();
      return new int[]{b.width(), b.height()};
    }
    DisplayMetrics m = s.getResources().getDisplayMetrics();
    return new int[]{m.widthPixels, m.heightPixels};
  }

  private static boolean arrastar(Controle s, String d) {
    int[] tam = tamanhoTela(s);
    float x = tam[0] / 2f, y = tam[1] / 2f;
    float dx = 0, dy = 0;
    if (d.startsWith("baixo")) dy = -tam[1] * 0.3f;
    else if (d.startsWith("cima")) dy = tam[1] * 0.3f;
    else if (d.startsWith("direita")) dx = -tam[0] * 0.35f;
    else dx = tam[0] * 0.35f;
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
      esperar(duracao + 150);
      return ok;
    } catch (Exception e) {
      return false;
    }
  }

  /** Espera a tela parar de mudar (mais rápido que esperar sempre um tempo fixo). */
  private static void esperarCalma() {
    long inicio = SystemClock.uptimeMillis();
    esperar(80);
    while (SystemClock.uptimeMillis() - inicio < 1800) {
      if (SystemClock.uptimeMillis() - ultimoEvento > 200) return;
      esperar(50);
    }
  }

  /** Atalho rápido (Rapido.java): espera um botão aparecer, pelo id ou pelo nome EXATO, e toca nele. */
  static boolean tocarQuandoAparecer(String[] ids, String[] nomes, long limiteMs) {
    long fim = SystemClock.uptimeMillis() + limiteMs;
    while (SystemClock.uptimeMillis() < fim) {
      Controle s = ativo;
      if (s == null) return false;
      AccessibilityNodeInfo raiz = s.getRootInActiveWindow();
      if (raiz != null) {
        for (String id : ids) {
          List<AccessibilityNodeInfo> l = raiz.findAccessibilityNodeInfosByViewId(id);
          if (l != null) for (AccessibilityNodeInfo n : l) {
            if (n.isVisibleToUser() && n.isEnabled() && clicar(s, n, false)) return true;
          }
        }
        List<AccessibilityNodeInfo> todos = new ArrayList<>();
        juntar(raiz, todos, 0);
        for (String nome : nomes) {
          String alvo = chave(nome);
          for (AccessibilityNodeInfo n : todos) {
            if (!n.isVisibleToUser()) continue;
            if (alvo.equals(chave(limpar(n.getContentDescription()))) || alvo.equals(chave(limpar(n.getText())))) {
              if (clicar(s, n, false)) return true;
            }
          }
        }
      }
      esperar(150);
    }
    return false;
  }

  /** Espera aparecer um botão cujo nome COMEÇA com o prefixo (ex.: "PS4" acha "PS4-364") e toca nele. */
  static boolean tocarComecando(String prefixo, long limiteMs) {
    String alvo = chave(prefixo).replace(" ", "");
    long fim = SystemClock.uptimeMillis() + limiteMs;
    while (SystemClock.uptimeMillis() < fim) {
      Controle s = ativo;
      if (s == null) return false;
      AccessibilityNodeInfo raiz = s.getRootInActiveWindow();
      if (raiz != null) {
        List<AccessibilityNodeInfo> todos = new ArrayList<>();
        juntar(raiz, todos, 0);
        for (AccessibilityNodeInfo n : todos) {
          if (!n.isVisibleToUser()) continue;
          String t = chave(limpar(n.getText())).replace(" ", "");
          String d = chave(limpar(n.getContentDescription())).replace(" ", "");
          if ((t.startsWith(alvo) && t.length() <= alvo.length() + 12) || (d.startsWith(alvo) && d.length() <= alvo.length() + 12)) {
            if (clicar(s, n, false)) return true;
          }
        }
      }
      esperar(150);
    }
    return false;
  }

  private static String textoTodo(AccessibilityNodeInfo n, int prof) {
    if (n == null || prof > 3) return "";
    StringBuilder sb = new StringBuilder(limpar(n.getText())).append(' ').append(limpar(n.getContentDescription()));
    for (int i = 0; i < n.getChildCount(); i++) sb.append(' ').append(textoTodo(n.getChild(i), prof + 1));
    return sb.toString();
  }

  /** "Wi-Fi, Ativado" vira "wifi ativado": sem acento, maiúscula ou pontuação. */
  static String chave(String s) {
    return Abridor.normalizar(s).replaceAll("[^a-z0-9 ]", "").replaceAll("\\s+", " ").trim();
  }

  private static String tirarAspas(String s) {
    return s.trim().replaceAll("^[\"'“”]+|[\"'“”]+$", "").trim();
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
