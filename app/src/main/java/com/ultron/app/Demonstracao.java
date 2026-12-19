package com.ultron.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ResolveInfo;
import android.graphics.Rect;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// APRENDER POR DEMONSTRAÇÃO: você faz uma vez, ele repete sempre.
// "Ultron, aprende isso" → ele vai para a tela inicial e grava seus toques e o que você digita em qualquer app.
// "Pronto, chama de pedir pizza" → salva. Depois, "pedir pizza" ou "faz pedir pizza" → ele repete sozinho, sem o
// Gemini (rápido e grátis). "Faz mandar bom dia com <texto>" troca o último texto digitado.
// Não grava senhas nem nada em apps de banco ou pagamento.
public class Demonstracao {
  static volatile boolean gravando = false;
  private static final int NOTIF = 4343;
  private static final int MAX_PASSOS = 40;
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";

  private static final Pattern COMECAR = Pattern.compile(U
      + "(aprende|aprenda|grava|grave|observa|observe|presta atencao|preste atencao) "
      + "(isso|isto|o que eu (fizer|vou fazer)|como (eu )?(faco|se faz)|minha tarefa)\\b.*$"
      + "|" + U + "(comeca|comecar|inicia|iniciar) (a )?(gravar|gravacao)( de rotina)?[.!]*$");
  private static final Pattern PARAR = Pattern.compile(U
      + "(pronto|terminei|acabei|para|pare|parar|finaliza|salva|salve)(?: de gravar| a gravacao)?"
      + "(?:[,.!]?\\s*(?:e\\s+)?(?:chama|chame|salva|salve|nomeia|nomeie|o nome (?:e|eh)|nome)"
      + "(?:\\s+(?:de|como|isso de|isso como|a rotina de|a rotina como))?\\s*[:,]?\\s+(.+?))?[.!]*$");
  private static final Pattern CANCELAR = Pattern.compile(U + "(cancela|cancele|descarta|descarte|esquece|esqueca) (a )?gravacao[.!]*$");
  private static final Pattern RODAR = Pattern.compile(U
      + "(?:faz|faca|executa|execute|roda|rode|repete|repita|inicia|inicie)(?: a)?(?: rotina)?(?: de)?\\s+(.+?)"
      + "(?:\\s+(?:com|dizendo|escrevendo|usando|para|pra)\\s+(.+))?[.!]*$");
  private static final Pattern LISTAR = Pattern.compile(
      "\\b(quais|que) (rotinas|tarefas|coisas) (voce )?(sabe|aprendeu|tem|gravou)\\b|\\bminhas rotinas\\b|\\blista (as )?rotinas\\b");
  private static final Pattern APAGAR = Pattern.compile(U + "(apaga|apague|esquece|esqueca|deleta|exclui) a rotina (de )?(.+?)[.!]*$");
  private static final Pattern RENOMEAR = Pattern.compile(U
      + "(renomeia|renomeie|muda o nome d)(a)? (rotina )?(.+?) para (.+?)[.!]*$");
  private static final Pattern BANCO = Pattern.compile(
      "(bank|banco|itau|bradesco|caixa|santander|nubank|inter|picpay|mercadopago|pagseguro|pagbank|c6|neon|sicoob|sicredi|"
      + "nextapp|bancobrasil|bb\\.|wallet|pay|binance|corretora|xpi|rico|clear|btg|original|pan\\.)");

  private static final List<JSONObject> passos = new ArrayList<>();
  private static String ultimoApp = null;
  private static boolean pulouSenha = false;
  private static Set<String> ignorar = new HashSet<>();
  private static Context app;

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  // ---------- comandos ----------
  static String comando(Context c, String fala) {
    String orig = fala.trim();
    String t = Abridor.normalizar(orig);
    if (gravando) {
      if (CANCELAR.matcher(t).find()) {
        parar(c);
        passos.clear();
        return "Gravação descartada, chefe.";
      }
      Matcher p = PARAR.matcher(t);
      if (p.find()) return salvar(c, p.group(2) == null ? null : nomeOriginal(orig, p.start(2), p.group(2)));
    }
    if (COMECAR.matcher(t).find()) return comecar(c);
    if (LISTAR.matcher(t).find()) return listar(c);
    Matcher a = APAGAR.matcher(t);
    if (a.find()) {
      String nome = acharNome(c, a.group(3));
      if (nome == null) return null;
      JSONObject todas = rotinas(c);
      todas.remove(nome);
      prefs(c).edit().putString("rotinas", todas.toString()).apply();
      return "Rotina " + nome + " apagada, chefe.";
    }
    Matcher r = RENOMEAR.matcher(t);
    if (r.find()) {
      String nome = acharNome(c, r.group(4));
      if (nome == null) return null;
      String novo = r.group(5).trim();
      JSONObject todas = rotinas(c);
      Object v = todas.opt(nome);
      todas.remove(nome);
      try {
        todas.put(novo, v);
      } catch (Exception ignorado) {
        return null;
      }
      prefs(c).edit().putString("rotinas", todas.toString()).apply();
      return "Agora a rotina se chama " + novo + ", chefe.";
    }
    // "faz pedir pizza", "pedir pizza" (o nome sozinho) ou "faz mandar bom dia com bom dia família"
    Matcher m = RODAR.matcher(t);
    String nome = null;
    String troca = null;
    if (m.find()) {
      nome = acharNome(c, m.group(1));
      if (nome != null && m.group(2) != null) troca = textoOriginal(orig, m.start(2));
      if (nome == null) { // o "com ..." pode fazer parte do nome
        nome = acharNome(c, (m.group(1) + (m.group(2) == null ? "" : " " + m.group(2))));
        troca = null;
      }
    }
    if (nome == null) nome = acharNome(c, t.replaceFirst(U, "").replaceAll("[.!?]+$", ""));
    if (nome == null) return null;
    return rodar(c, nome, troca);
  }

  /** Para a mente própria: rotinas gravadas só rodam quando o chefe manda. */
  static boolean ehRotina(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    if (COMECAR.matcher(t).find()) return true;
    Matcher m = RODAR.matcher(t);
    if (m.find() && (acharNome(c, m.group(1)) != null
        || acharNome(c, m.group(1) + (m.group(2) == null ? "" : " " + m.group(2))) != null)) return true;
    return acharNome(c, t.replaceFirst(U, "").replaceAll("[.!?]+$", "")) != null;
  }

  private static String comecar(Context c) {
    if (!Controle.ligado()) {
      Controle.pedirPermissao(c);
      return "Para eu aprender, ligue o 'ULTRON - controle de apps' na Acessibilidade, chefe. Abri a tela para você.";
    }
    if (!Controle.gravarEventos(true)) return "Não consegui ligar a gravação, chefe.";
    app = c.getApplicationContext();
    passos.clear();
    ultimoApp = null;
    pulouSenha = false;
    ignorar = pacotesIgnorados(c);
    gravando = true;
    notificar(c, true);
    return "Gravando, chefe. Vá para a tela inicial e faça a tarefa do começo ao fim. No fim, me chame ou toque na "
        + "notificação e diga: pronto, chama de, e o nome.";
  }

  private static void parar(Context c) {
    gravando = false;
    Controle.gravarEventos(false);
    notificar(c, false);
  }

  private static String salvar(Context c, String nome) {
    parar(c);
    // tira o final: o toque que abriu o ULTRON de volta não faz parte da tarefa
    while (!passos.isEmpty() && passos.get(passos.size() - 1).optString("tipo").equals("abrir")) passos.remove(passos.size() - 1);
    if (passos.isEmpty()) return "Não gravei nenhum passo, chefe. Comece de novo com: aprende isso.";
    JSONObject todas = rotinas(c);
    if (nome == null || nome.trim().isEmpty()) {
      int n = 1;
      while (todas.has("rotina " + n)) n++;
      nome = "rotina " + n;
    }
    nome = nome.trim().replaceAll("[.!?]+$", "");
    try {
      JSONArray lista = new JSONArray();
      for (JSONObject p : passos) lista.put(p);
      todas.put(nome, new JSONObject().put("passos", lista).put("criada", System.currentTimeMillis()));
    } catch (Exception e) {
      return "Não consegui salvar, chefe.";
    }
    prefs(c).edit().putString("rotinas", todas.toString()).apply();
    int total = passos.size();
    passos.clear();
    return "Aprendi " + nome + " com " + total + " passos, chefe" + (pulouSenha ? " (pulei a senha que você digitou)" : "")
        + ". Para repetir, é só dizer: " + nome + ".";
  }

  private static String listar(Context c) {
    JSONObject todas = rotinas(c);
    if (todas.length() == 0) return "Ainda não aprendi nenhuma rotina, chefe. Diga: aprende isso, e me mostre.";
    List<String> nomes = new ArrayList<>();
    for (Iterator<String> it = todas.keys(); it.hasNext(); ) nomes.add(it.next());
    return "Eu sei fazer: " + String.join(", ", nomes) + ".";
  }

  static JSONObject rotinas(Context c) {
    try {
      return new JSONObject(prefs(c).getString("rotinas", "{}"));
    } catch (Exception e) {
      return new JSONObject();
    }
  }

  /** O nome salvo que bate com o que foi falado (sem acento e sem artigo), ou null. */
  private static String acharNome(Context c, String falado) {
    if (falado == null) return null;
    String f = limpo(falado);
    if (f.isEmpty()) return null;
    JSONObject todas = rotinas(c);
    for (Iterator<String> it = todas.keys(); it.hasNext(); ) {
      String k = it.next();
      if (limpo(k).equals(f)) return k;
    }
    return null;
  }

  private static String limpo(String s) {
    return Abridor.normalizar(s).replaceAll("^(a |o |de |da |do )+", "").replaceAll("^rotina (de |do |da )?", "")
        .replaceAll("[^a-z0-9 ]", "").replaceAll("\\s+", " ").trim();
  }

  private static String nomeOriginal(String orig, int inicio, String normalizado) {
    if (Abridor.normalizar(orig).length() == orig.length() && inicio <= orig.length()) return orig.substring(inicio).trim();
    return normalizado;
  }

  private static String textoOriginal(String orig, int inicio) {
    if (Abridor.normalizar(orig).length() == orig.length() && inicio <= orig.length()) return orig.substring(inicio).trim();
    return Abridor.normalizar(orig).substring(inicio).trim();
  }

  // ---------- gravar ----------
  /** Chamado pelo Controle a cada toque ou digitação enquanto grava. */
  static void evento(Controle s, AccessibilityEvent e) {
    CharSequence pc = e.getPackageName();
    if (pc == null) return;
    String pacote = pc.toString();
    if (ignorar.contains(pacote) || pacote.startsWith("com.android.systemui")) return;
    if (BANCO.matcher(pacote.toLowerCase(Locale.ROOT)).find()) {
      parar(s);
      passos.clear();
      Proativo.dizer(s, "Parei a gravação, chefe. Eu não gravo nada em app de banco ou de pagamento.", () -> { });
      return;
    }
    if (passos.size() >= MAX_PASSOS) return;
    int tipo = e.getEventType();
    if (tipo != AccessibilityEvent.TYPE_VIEW_CLICKED && tipo != AccessibilityEvent.TYPE_VIEW_LONG_CLICKED
        && tipo != AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) return;
    try {
      if (!pacote.equals(ultimoApp)) {
        passos.add(new JSONObject().put("tipo", "abrir").put("pacote", pacote));
        ultimoApp = pacote;
      }
      AccessibilityNodeInfo n = e.getSource();
      if (tipo == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
        if (e.isPassword() || (n != null && n.isPassword())) {
          pulouSenha = true;
          return;
        }
        String texto = n != null && n.getText() != null ? n.getText().toString()
            : e.getText().isEmpty() ? "" : String.valueOf(e.getText().get(0));
        String id = n == null || n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName();
        String dica = n == null || n.getHintText() == null ? "" : n.getHintText().toString();
        if (texto.equals(dica)) texto = ""; // campo vazio mostrando a dica
        JSONObject ult = passos.get(passos.size() - 1);
        if (ult.optString("tipo").equals("digitar") && ult.optString("id").equals(id) && ult.optString("dica").equals(dica)) {
          ult.put("texto", texto); // vai juntando a digitação no mesmo campo
        } else {
          passos.add(new JSONObject().put("tipo", "digitar").put("pacote", pacote).put("id", id).put("dica", dica)
              .put("texto", texto));
        }
        return;
      }
      if (n != null && n.isEditable()) return; // tocar no campo: o passo de digitar já resolve
      JSONObject p = new JSONObject().put("tipo", tipo == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED ? "segurar" : "tocar")
          .put("pacote", pacote);
      if (n != null) {
        if (n.getViewIdResourceName() != null) p.put("id", n.getViewIdResourceName());
        String txt = n.getText() == null ? "" : n.getText().toString().trim();
        String desc = n.getContentDescription() == null ? "" : n.getContentDescription().toString().trim();
        if (txt.isEmpty() && desc.isEmpty()) txt = primeiroTexto(n, 0);
        if (!txt.isEmpty() && txt.length() <= 80) p.put("texto", txt);
        if (!desc.isEmpty() && desc.length() <= 80) p.put("desc", desc);
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        DisplayMetrics dm = s.getResources().getDisplayMetrics();
        p.put("x", Math.round(1000.0 * r.centerX() / dm.widthPixels) / 1000.0);
        p.put("y", Math.round(1000.0 * r.centerY() / dm.heightPixels) / 1000.0);
      } else if (!e.getText().isEmpty()) {
        p.put("texto", String.valueOf(e.getText().get(0)));
      }
      passos.add(p);
    } catch (Exception ignorado) {
      // evento estranho: pula
    }
  }

  private static String primeiroTexto(AccessibilityNodeInfo n, int prof) {
    if (n == null || prof > 4) return "";
    for (int i = 0; i < n.getChildCount(); i++) {
      AccessibilityNodeInfo f = n.getChild(i);
      if (f == null) continue;
      if (f.getText() != null && f.getText().toString().trim().length() > 0) return f.getText().toString().trim();
      if (f.getContentDescription() != null && f.getContentDescription().toString().trim().length() > 0)
        return f.getContentDescription().toString().trim();
      String x = primeiroTexto(f, prof + 1);
      if (!x.isEmpty()) return x;
    }
    return "";
  }

  /** Tela inicial, teclados e o próprio ULTRON não entram na gravação. */
  private static Set<String> pacotesIgnorados(Context c) {
    Set<String> s = new HashSet<>();
    s.add(c.getPackageName());
    s.add("android");
    try {
      for (ResolveInfo r : c.getPackageManager().queryIntentActivities(
          new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)) {
        if (r.activityInfo != null) s.add(r.activityInfo.packageName);
      }
    } catch (Exception ignorado) {
      // segue
    }
    try {
      InputMethodManager imm = (InputMethodManager) c.getSystemService(Context.INPUT_METHOD_SERVICE);
      if (imm != null) for (InputMethodInfo i : imm.getEnabledInputMethodList()) s.add(i.getPackageName());
    } catch (Exception ignorado) {
      // segue
    }
    for (String x : new String[]{"com.miui.home", "com.mi.android.globallauncher", "com.google.android.apps.nexuslauncher",
        "com.android.launcher3", "com.miui.securitycenter"}) s.add(x);
    return s;
  }

  // ---------- repetir ----------
  private static String rodar(Context c, String nome, String troca) {
    if (!Controle.ligado()) {
      Controle.pedirPermissao(c);
      return "Para repetir, ligue o 'ULTRON - controle de apps' na Acessibilidade, chefe. Abri a tela.";
    }
    JSONObject r = rotinas(c).optJSONObject(nome);
    JSONArray lista = r == null ? null : r.optJSONArray("passos");
    if (lista == null || lista.length() == 0) return "Essa rotina está vazia, chefe.";
    final Context ctx = c.getApplicationContext();
    new Thread(() -> {
      String erro = executar(ctx, lista, troca);
      if (erro != null) {
        Proativo.notificar(ctx, NOTIF + 1, "ULTRON: " + nome, erro, new Intent(ctx, MainActivity.class));
        Proativo.dizer(ctx, "Chefe, parei a rotina " + nome + ": " + erro + ". Se o app mudou, me ensine de novo.", () -> { });
      }
    }).start();
    return "Fazendo " + nome + ", chefe.";
  }

  /** Repete os passos. Devolve null se tudo deu certo, ou onde parou. */
  private static String executar(Context c, JSONArray lista, String troca) {
    int ultimoDigitar = -1;
    for (int i = 0; i < lista.length(); i++) if (lista.optJSONObject(i).optString("tipo").equals("digitar")) ultimoDigitar = i;
    SystemClock.sleep(600); // o ULTRON sai da frente
    for (int i = 0; i < lista.length(); i++) {
      JSONObject p = lista.optJSONObject(i);
      if (p == null) continue;
      try {
        if (p.optString("tipo").equals("abrir")) {
          String pacote = p.optString("pacote");
          if (!esperarApp(pacote, 2500)) {
            Intent abrir = c.getPackageManager().getLaunchIntentForPackage(pacote);
            if (abrir == null) return "o app " + pacote + " não está instalado";
            abrir.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(abrir);
            if (!esperarApp(pacote, 8000)) return "o app não abriu";
          }
          SystemClock.sleep(700);
          continue;
        }
        JSONObject passo = p;
        if (i == ultimoDigitar && troca != null && !troca.isEmpty()) passo = new JSONObject(p.toString()).put("texto", troca);
        String falha = Controle.repetir(passo, 7000);
        if (falha != null) return "no passo " + (i + 1) + ", " + falha;
      } catch (Exception e) {
        return "no passo " + (i + 1) + " deu erro";
      }
    }
    return null;
  }

  private static boolean esperarApp(String pacote, long ms) {
    long fim = SystemClock.uptimeMillis() + ms;
    while (SystemClock.uptimeMillis() < fim) {
      if (pacote.equals(Controle.appNaFrente())) return true;
      SystemClock.sleep(200);
    }
    return false;
  }

  // ---------- aviso de gravação ----------
  private static void notificar(Context c, boolean ligar) {
    try {
      NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
      if (nm == null) return;
      if (!ligar) {
        nm.cancel(NOTIF);
        return;
      }
      nm.createNotificationChannel(new NotificationChannel("ultron_gravando", "ULTRON gravando", NotificationManager.IMPORTANCE_LOW));
      Intent fim = new Intent(c, MainActivity.class).putExtra("pedido", "pronto").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
      PendingIntent toque = PendingIntent.getActivity(c, NOTIF, fim, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
      Notification n = new Notification.Builder(c, "ultron_gravando")
          .setContentTitle("ULTRON está aprendendo")
          .setContentText("Faça a tarefa. Toque aqui quando terminar.")
          .setSmallIcon(android.R.drawable.ic_media_play)
          .setOngoing(true)
          .setContentIntent(toque)
          .build();
      nm.notify(NOTIF, n);
    } catch (Exception ignorado) {
      // sem notificação
    }
  }
}
