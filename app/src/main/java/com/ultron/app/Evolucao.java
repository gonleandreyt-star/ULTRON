package com.ultron.app;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// AUTO-EVOLUÇÃO: o ULTRON programa a si mesmo.
// "Ultron, aprende a <função>" → ele lê o próprio código no GitHub, o Gemini escreve a mudança, ele faz o commit,
// espera o GitHub Actions montar o APK, lê os erros e corrige sozinho (até 3 tentativas). Se não der, desfaz tudo.
// Quando dá certo, baixa e instala a versão nova. "Desfaz a última evolução" volta para antes.
public class Evolucao {
  private static final String REPO = "gonleandreyt-star/ULTRON";
  // escrito em pedaços de propósito: a troca de nomes do transformar não pode mexer no endereço do repositório base
  private static final String BASE = "gonleandreyt-star/" + "J" + "arvis-3.0";
  private static final String PASTA = "app/src/main/java/com/ultron/app/";
  private static final String PASTA_BASE = "app/src/main/java/com/jarvis/pessoal/";
  private static final int TENTATIVAS = 3;
  private static final int NOTIF = 4242;

  private static final Pattern TOKEN = Pattern.compile("\\b(github_pat_[A-Za-z0-9_]{20,}|ghp_[A-Za-z0-9]{20,})\\b");
  private static final Pattern PEDIDO = Pattern.compile(
      "^(?:(?:ultron|ultra|ultrom)[,\\s]+)?(?:por favor[,\\s]+)?(?:aprende a|aprenda a|evolui|evolua|"
          + "se evolui|se evolua|evolucao[:,]|programa em voce|se programa|se programe|"
          + "cria em voce|crie em voce|adiciona em voce|adicione em voce)\\s*[:,]?\\s+(.+)$");
  private static final Pattern STATUS = Pattern.compile("\\b(como (esta|ta|vai) a evolucao|status da evolucao|ja evoluiu|terminou de evoluir)\\b");
  private static final Pattern DESFAZER = Pattern.compile("\\b(desfaz|desfaca|desfazer|reverte|reverta|cancela|cancele) (a )?(ultima )?evolucao\\b");
  private static final Pattern COMO = Pattern.compile("\\b(como (configuro|ativo|ligo) a evolucao|configura(r)? a evolucao|token do github)\\b");

  private static volatile boolean rodando = false;
  private static volatile String etapa = "";
  private static WeakReference<Activity> tela = new WeakReference<>(null);

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  // ---------- comandos de voz/texto ----------
  static String comando(Context c, String fala) {
    if (c instanceof Activity) tela = new WeakReference<>((Activity) c);
    Matcher tk = TOKEN.matcher(fala);
    if (tk.find()) {
      prefs(c).edit().putString("github_token", tk.group(1)).apply();
      return "Token do GitHub guardado, chefe. Agora eu posso evoluir. Diga, por exemplo: aprende a me avisar quando a bateria passar de 90 por cento.";
    }
    String t = Abridor.normalizar(fala.trim());
    if (COMO.matcher(t).find()) return comoConfigurar();
    if (STATUS.matcher(t).find()) return rodando ? "Evoluindo, chefe: " + etapa : "Nenhuma evolução em andamento, chefe.";
    if (DESFAZER.matcher(t).find()) {
      if (rodando) return "Ainda estou no meio de uma evolução, chefe. Espere terminar.";
      if (token(c).isEmpty()) return comoConfigurar();
      String antes = prefs(c).getString("evolucao_antes", "");
      if (antes.isEmpty()) return "Não tenho nenhuma evolução para desfazer, chefe.";
      iniciar(c, null, antes);
      return "Voltando para a versão de antes da última evolução, chefe. Em alguns minutos eu reinstalo.";
    }
    Matcher m = PEDIDO.matcher(t);
    if (!m.find()) return null;
    if (token(c).isEmpty()) return comoConfigurar();
    if (prefs(c).getString("chave", "").isEmpty()) return "Preciso da chave do Gemini para evoluir, chefe.";
    if (rodando) return "Já estou evoluindo, chefe: " + etapa + ". Uma transformação de cada vez.";
    // usa o pedido como foi dito (com acentos), sem a palavra de comando
    String f = fala.trim();
    String pedido = m.group(1);
    int corte = f.length() - m.group(1).length();
    if (corte > 0 && corte < f.length()) pedido = f.substring(corte).trim();
    iniciar(c, pedido, null);
    return "Entendido, chefe. Vou reescrever meu próprio código para " + pedido
        + ". Isso leva uns 5 a 10 minutos. Eu aviso quando a nova versão estiver pronta.";
  }

  private static String comoConfigurar() {
    return "Para eu evoluir sozinho, preciso de um token do GitHub. No GitHub, vá em Settings, Developer settings, "
        + "Personal access tokens, Fine-grained tokens, Generate new token. Escolha só o repositório ULTRON, e em "
        + "permissões marque Contents: Read and write, e Actions: Read-only. Copie o token e cole aqui na conversa.";
  }

  private static String token(Context c) {
    return prefs(c).getString("github_token", "");
  }

  private static void iniciar(Context c, String pedido, String voltarPara) {
    final Context app = c.getApplicationContext();
    rodando = true;
    etapa = "começando";
    new Thread(() -> {
      try {
        if (pedido != null) evoluir(app, pedido);
        else desfazer(app, voltarPara);
      } catch (Exception e) {
        avisar(app, "A evolução parou por um erro: " + e.getMessage() + ". Nada foi instalado, chefe.", true);
      } finally {
        rodando = false;
        etapa = "";
      }
    }).start();
  }

  // =====================================================================
  // O ciclo da evolução
  // =====================================================================
  private static void evoluir(Context c, String pedido) throws Exception {
    String tk = token(c);
    String chave = prefs(c).getString("chave", "");
    progresso(c, "lendo meu próprio código");
    String inicio = cabeca(tk);
    String arvoreInicial = arvoreDe(tk, inicio);
    Map<String, String> codigo = lerCodigo(tk, inicio);
    Map<String, String> base = lerBase(codigo);

    String erro = null;
    String atual = inicio;
    Map<String, String> mudados = new LinkedHashMap<>();
    String resumo = "";
    for (int tentativa = 1; tentativa <= TENTATIVAS; tentativa++) {
      progresso(c, tentativa == 1 ? "escrevendo o novo código" : "corrigindo erros, tentativa " + tentativa);
      String instrucao = erro == null ? pedidoInicial(pedido, codigo, base)
          : pedidoCorrecao(pedido, codigo, mudados, erro);
      JSONObject plano = new JSONObject(limparJson(Agente.programar(chave, SISTEMA, instrucao)));
      if (!plano.optBoolean("pode", true)) {
        avisar(c, "Não vou fazer essa evolução, chefe: " + plano.optString("motivo", "não é possível com segurança") + ".", true);
        return;
      }
      if (erro == null) resumo = plano.optString("resumo", pedido);
      Map<String, String> novos;
      try {
        novos = aplicar(plano, codigo, base);
      } catch (Exception e) {
        erro = "As edições não puderam ser aplicadas: " + e.getMessage();
        continue;
      }
      if (novos.isEmpty()) {
        erro = "Você não devolveu nenhuma mudança.";
        continue;
      }
      progresso(c, "enviando o código para o GitHub");
      atual = commit(tk, atual, novos, "ULTRON evoluiu: " + curto(pedido, 60) + (tentativa > 1 ? " (correção " + tentativa + ")" : ""));
      codigo.putAll(novos);
      mudados.putAll(novos);
      progresso(c, "montando a nova versão no GitHub Actions");
      String[] r = esperarBuild(tk, atual);
      if ("success".equals(r[0])) {
        prefs(c).edit().putString("evolucao_antes", inicio).putString("evolucao_resumo", resumo).apply();
        concluir(c, "Evolução concluída, chefe. " + resumo + " Toque em instalar para a nova versão entrar.");
        return;
      }
      erro = r[1];
    }
    // não deu: volta o repositório para como estava, sem montar de novo
    progresso(c, "desfazendo as mudanças");
    commitArvore(tk, cabeca(tk), arvoreInicial, "ULTRON: desfaz evolução que não compilou [skip ci]");
    avisar(c, "Não consegui evoluir para " + curto(pedido, 80) + " depois de " + TENTATIVAS
        + " tentativas, chefe. Desfiz as mudanças e continuo como antes. Tente descrever a função de outro jeito.", true);
  }

  private static void desfazer(Context c, String antes) throws Exception {
    String tk = token(c);
    progresso(c, "voltando o código para antes da última evolução");
    String cabeca = commitArvore(tk, cabeca(tk), arvoreDe(tk, antes), "ULTRON: volta para antes da última evolução");
    progresso(c, "montando a versão anterior");
    String[] r = esperarBuild(tk, cabeca);
    if ("success".equals(r[0])) {
      prefs(c).edit().remove("evolucao_antes").apply();
      concluir(c, "Versão anterior pronta, chefe. Toque em instalar para voltar.");
    } else {
      avisar(c, "A versão anterior não montou, chefe. Veja o GitHub Actions.", true);
    }
  }

  // =====================================================================
  // Gemini: o que ele recebe
  // =====================================================================
  private static final String SISTEMA =
      "Você é o engenheiro que mantém o código do ULTRON, um app Android (Java, minSdk 26, targetSdk 34, sem Kotlin) "
      + "de assistente pessoal por voz, em português do Brasil. Você recebe o código atual e um pedido do dono (o 'chefe') "
      + "e devolve as mudanças em JSON. COMO O PROJETO FUNCIONA: o GitHub Actions (arquivo ultron.yml, que você NÃO pode "
      + "mudar) cria o manifesto, alguns arquivos (Abridor, AssistService...), copia os arquivos do JARVIS (repositório base) "
      + "que não existirem no ULTRON e roda o transformar.py, que troca pacote, nomes e cores e ajusta o manifesto. "
      + "Para mudar um arquivo do JARVIS, edite-o com o caminho da pasta do ULTRON (o sistema copia o original e aplica "
      + "suas edições). Para permissões ou serviços novos no manifesto, edite o transformar.py (siga o padrão que já existe). "
      + "Novas ações do Gemini entram como ferramenta no Agente.java (funcao + case em ferramenta); comandos rápidos sem "
      + "Gemini entram no Cerebro.comando. Siga o estilo: comentários curtos em português, falas tratando o usuário por "
      + "'chefe', com a personalidade confiante e irônica do ULTRON. "
      + "REGRAS: só use o Android SDK, Java padrão e org.json (sem bibliotecas novas). Não mude o ultron.yml. Não remova as "
      + "regras de segurança existentes (pedir confirmação antes de enviar mensagens, pagar, comprar ou apagar). Não envie "
      + "dados do chefe para nenhum serviço novo além de Gemini, GitHub e ElevenLabs, não esconda o que o app faz e não "
      + "crie nada que espione, engane ou prejudique outras pessoas ou que burle a segurança de outros apps. Se o pedido "
      + "quebrar essas regras ou for impossível no Android sem root, responda pode=false com o motivo. "
      + "Mude o mínimo necessário e mantenha tudo compilando (imports, tipos, métodos que existem de verdade). "
      + "FORMATO (só JSON): {\"pode\": true, \"motivo\": \"\", \"resumo\": \"uma frase para o ULTRON falar ao chefe dizendo o "
      + "que ganhou e como usar\", \"novos\": [{\"caminho\": \"app/src/main/java/com/ultron/app/Nome.java\", \"conteudo\": "
      + "\"arquivo completo\"}], \"edicoes\": [{\"caminho\": \"app/src/main/java/com/ultron/app/Agente.java\", \"procurar\": "
      + "\"trecho EXATO que existe uma única vez no arquivo atual\", \"substituir\": \"trecho novo\"}]}. Use edicoes para "
      + "arquivos existentes (trechos curtos, com contexto suficiente para serem únicos) e novos só para arquivos novos. "
      + "Caminhos permitidos: app/src/main/java/com/ultron/app/*.java e transformar.py.";

  private static String pedidoInicial(String pedido, Map<String, String> codigo, Map<String, String> base) {
    StringBuilder sb = new StringBuilder("PEDIDO DO CHEFE: ").append(pedido).append("\n\n=== CÓDIGO ATUAL DO ULTRON ===\n");
    for (Map.Entry<String, String> e : codigo.entrySet()) {
      sb.append("\n----- ").append(e.getKey()).append(" -----\n").append(e.getValue()).append('\n');
    }
    sb.append("\n=== ARQUIVOS DO JARVIS USADOS COMO BASE (pacote com.jarvis.pessoal; viram com.ultron.app na montagem) ===\n");
    for (Map.Entry<String, String> e : base.entrySet()) {
      sb.append("\n----- ").append(PASTA).append(e.getKey()).append(" (vem do JARVIS) -----\n").append(e.getValue()).append('\n');
    }
    return sb.toString();
  }

  private static String pedidoCorrecao(String pedido, Map<String, String> codigo, Map<String, String> mudados, String erro) {
    StringBuilder sb = new StringBuilder("PEDIDO DO CHEFE: ").append(pedido)
        .append("\n\nSuas mudanças já foram aplicadas, mas a montagem FALHOU. Corrija com novas edições sobre o código ")
        .append("ATUAL abaixo (não repita edições já feitas).\n\n=== ERRO DA MONTAGEM ===\n").append(erro)
        .append("\n\n=== ARQUIVOS QUE VOCÊ MUDOU (versão atual) ===\n");
    for (Map.Entry<String, String> e : mudados.entrySet()) {
      sb.append("\n----- ").append(e.getKey()).append(" -----\n").append(e.getValue()).append('\n');
    }
    sb.append("\n=== OUTROS ARQUIVOS DO ULTRON (para consulta) ===\n");
    for (Map.Entry<String, String> e : codigo.entrySet()) {
      if (mudados.containsKey(e.getKey())) continue;
      sb.append("\n----- ").append(e.getKey()).append(" -----\n").append(e.getValue()).append('\n');
    }
    return sb.toString();
  }

  /** Aplica o plano do Gemini sobre o código atual. Devolve caminho → conteúdo novo. */
  private static Map<String, String> aplicar(JSONObject plano, Map<String, String> codigo, Map<String, String> base) throws Exception {
    Map<String, String> saida = new LinkedHashMap<>();
    JSONArray novos = plano.optJSONArray("novos");
    for (int i = 0; novos != null && i < novos.length(); i++) {
      JSONObject n = novos.getJSONObject(i);
      String caminho = permitido(n.optString("caminho"));
      saida.put(caminho, n.optString("conteudo"));
    }
    JSONArray eds = plano.optJSONArray("edicoes");
    for (int i = 0; eds != null && i < eds.length(); i++) {
      JSONObject e = eds.getJSONObject(i);
      String caminho = permitido(e.optString("caminho"));
      String atual = saida.containsKey(caminho) ? saida.get(caminho) : codigo.get(caminho);
      if (atual == null && caminho.startsWith(PASTA)) atual = base.get(caminho.substring(PASTA.length()));
      if (atual == null) throw new Exception("o arquivo " + caminho + " não existe");
      String procurar = e.optString("procurar");
      int pos = procurar.isEmpty() ? -1 : atual.indexOf(procurar);
      if (pos < 0) throw new Exception("trecho não encontrado em " + caminho + ": " + curto(procurar, 120));
      if (atual.indexOf(procurar, pos + 1) >= 0) throw new Exception("trecho aparece mais de uma vez em " + caminho);
      saida.put(caminho, atual.substring(0, pos) + e.optString("substituir") + atual.substring(pos + procurar.length()));
    }
    return saida;
  }

  private static String permitido(String caminho) throws Exception {
    String c = caminho.trim().replaceAll("^/+", "");
    if (c.equals("transformar.py")) return c;
    if (c.startsWith(PASTA) && c.endsWith(".java") && !c.substring(PASTA.length()).contains("/") && !c.contains(".."))
      return c;
    throw new Exception("caminho não permitido: " + caminho);
  }

  private static String limparJson(String s) {
    String t = s.trim();
    if (t.startsWith("```")) t = t.replaceAll("^```(?:json)?\\s*", "").replaceAll("\\s*```$", "");
    return t;
  }

  // =====================================================================
  // GitHub
  // =====================================================================
  private static String cabeca(String tk) throws Exception {
    return api(tk, "GET", "/repos/" + REPO + "/git/ref/heads/main", null).getJSONObject("object").getString("sha");
  }

  private static String arvoreDe(String tk, String commit) throws Exception {
    return api(tk, "GET", "/repos/" + REPO + "/git/commits/" + commit, null).getJSONObject("tree").getString("sha");
  }

  private static Map<String, String> lerCodigo(String tk, String commit) throws Exception {
    Map<String, String> m = new LinkedHashMap<>();
    JSONArray itens = api(tk, "GET", "/repos/" + REPO + "/git/trees/" + commit + "?recursive=1", null).getJSONArray("tree");
    List<String> caminhos = new ArrayList<>();
    for (int i = 0; i < itens.length(); i++) {
      String p = itens.getJSONObject(i).getString("path");
      if ((p.startsWith(PASTA) && p.endsWith(".java") && !p.contains(" ")) || p.equals("transformar.py")
          || p.equals(".github/workflows/ultron.yml")) caminhos.add(p);
    }
    for (String p : caminhos) m.put(p, cru(tk, REPO, p, commit));
    return m;
  }

  /** Os arquivos do JARVIS que o ULTRON ainda não tem (nome → conteúdo). */
  private static Map<String, String> lerBase(Map<String, String> codigo) {
    Map<String, String> m = new LinkedHashMap<>();
    try {
      JSONArray itens = api(null, "GET", "/repos/" + BASE + "/git/trees/main?recursive=1", null).getJSONArray("tree");
      for (int i = 0; i < itens.length(); i++) {
        String p = itens.getJSONObject(i).getString("path");
        if (!p.startsWith(PASTA_BASE) || !p.endsWith(".java")) continue;
        String nome = p.substring(PASTA_BASE.length());
        if (nome.contains("/") || codigo.containsKey(PASTA + nome)) continue;
        m.put(nome, cru(null, BASE, p, "main"));
      }
    } catch (Exception ignorado) {
      // sem a base: o Gemini trabalha só com o código do ULTRON
    }
    return m;
  }

  private static String commit(String tk, String pai, Map<String, String> arquivos, String msg) throws Exception {
    JSONArray itens = new JSONArray();
    for (Map.Entry<String, String> e : arquivos.entrySet()) {
      itens.put(new JSONObject().put("path", e.getKey()).put("mode", "100644").put("type", "blob").put("content", e.getValue()));
    }
    String arvore = api(tk, "POST", "/repos/" + REPO + "/git/trees",
        new JSONObject().put("base_tree", arvoreDe(tk, pai)).put("tree", itens)).getString("sha");
    return novoCommit(tk, pai, arvore, msg);
  }

  private static String commitArvore(String tk, String pai, String arvore, String msg) throws Exception {
    return novoCommit(tk, pai, arvore, msg);
  }

  private static String novoCommit(String tk, String pai, String arvore, String msg) throws Exception {
    String sha = api(tk, "POST", "/repos/" + REPO + "/git/commits", new JSONObject().put("message", msg)
        .put("tree", arvore).put("parents", new JSONArray().put(pai))).getString("sha");
    api(tk, "PATCH", "/repos/" + REPO + "/git/refs/heads/main", new JSONObject().put("sha", sha));
    return sha;
  }

  /** Espera o GitHub Actions terminar. Devolve {conclusão, erros}. */
  private static String[] esperarBuild(String tk, String sha) throws Exception {
    long limite = System.currentTimeMillis() + 25 * 60_000L;
    long id = -1;
    while (System.currentTimeMillis() < limite) {
      Thread.sleep(20_000);
      JSONArray runs = api(tk, "GET", "/repos/" + REPO + "/actions/runs?head_sha=" + sha + "&per_page=1", null)
          .optJSONArray("workflow_runs");
      if (runs == null || runs.length() == 0) continue;
      JSONObject run = runs.getJSONObject(0);
      id = run.getLong("id");
      if (!"completed".equals(run.optString("status"))) continue;
      String conclusao = run.optString("conclusion");
      if ("success".equals(conclusao)) return new String[]{"success", ""};
      return new String[]{conclusao, erros(tk, id)};
    }
    return new String[]{"timeout", "A montagem demorou demais (mais de 25 minutos)."};
  }

  /** Pega o registro da montagem e separa só as linhas de erro. */
  private static String erros(String tk, long run) {
    try {
      JSONArray jobs = api(tk, "GET", "/repos/" + REPO + "/actions/runs/" + run + "/jobs", null).getJSONArray("jobs");
      long job = jobs.getJSONObject(0).getLong("id");
      HttpURLConnection h = abrir(tk, "GET", "https://api.github.com/repos/" + REPO + "/actions/jobs/" + job + "/logs");
      h.setInstanceFollowRedirects(false);
      String local = h.getHeaderField("Location");
      h.disconnect();
      if (local == null) return "não consegui ler o registro da montagem";
      HttpURLConnection d = (HttpURLConnection) new URL(local).openConnection();
      d.setConnectTimeout(15000);
      d.setReadTimeout(60000);
      String log = ler(d.getInputStream());
      d.disconnect();
      String[] ls = log.split("\n");
      StringBuilder sb = new StringBuilder();
      for (int i = 0; i < ls.length && sb.length() < 7000; i++) {
        String l = ls[i].replaceFirst("^\\S+Z ", "");
        if (l.matches(".*(error:|ERROR|FAILED|Traceback|Exception|What went wrong|cannot find symbol|e: ).*")) {
          sb.append(l).append('\n');
          for (int j = i + 1; j < Math.min(ls.length, i + 4); j++) sb.append(ls[j].replaceFirst("^\\S+Z ", "")).append('\n');
        }
      }
      if (sb.length() == 0) {
        for (int i = Math.max(0, ls.length - 40); i < ls.length; i++) sb.append(ls[i].replaceFirst("^\\S+Z ", "")).append('\n');
      }
      return sb.toString();
    } catch (Exception e) {
      return "não consegui ler o registro da montagem: " + e.getMessage();
    }
  }

  // ---------- HTTP ----------
  private static HttpURLConnection abrir(String tk, String metodo, String url) throws Exception {
    HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
    h.setRequestMethod(metodo); // o HttpURLConnection do Android aceita PATCH
    h.setConnectTimeout(15000);
    h.setReadTimeout(60000);
    h.setRequestProperty("Accept", "application/vnd.github+json");
    h.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
    h.setRequestProperty("User-Agent", "ULTRON");
    if (tk != null && !tk.isEmpty()) h.setRequestProperty("Authorization", "Bearer " + tk);
    return h;
  }

  private static JSONObject api(String tk, String metodo, String caminho, JSONObject corpo) throws Exception {
    HttpURLConnection h = abrir(tk, metodo, "https://api.github.com" + caminho);
    if (corpo != null) {
      h.setDoOutput(true);
      h.setRequestProperty("Content-Type", "application/json");
      try (OutputStream os = h.getOutputStream()) {
        os.write(corpo.toString().getBytes(StandardCharsets.UTF_8));
      }
    }
    int codigo = h.getResponseCode();
    String txt = ler(codigo < 300 ? h.getInputStream() : h.getErrorStream());
    h.disconnect();
    if (codigo == 401) throw new Exception("o token do GitHub não vale mais. Crie outro e cole na conversa");
    if (codigo == 403 || codigo == 404) throw new Exception("o GitHub recusou (" + codigo + "). Confira as permissões do token");
    if (codigo >= 300) throw new Exception("GitHub respondeu " + codigo + ": " + curto(txt, 200));
    String t = txt.trim();
    return t.startsWith("[") ? new JSONObject().put("lista", new JSONArray(t)) : new JSONObject(t.isEmpty() ? "{}" : t);
  }

  private static String cru(String tk, String repo, String caminho, String ref) throws Exception {
    StringBuilder p = new StringBuilder();
    for (String parte : caminho.split("/")) {
      if (p.length() > 0) p.append('/');
      p.append(URLEncoder.encode(parte, "UTF-8").replace("+", "%20"));
    }
    HttpURLConnection h = abrir(tk, "GET", "https://api.github.com/repos/" + repo + "/contents/" + p + "?ref=" + ref);
    h.setRequestProperty("Accept", "application/vnd.github.raw");
    int codigo = h.getResponseCode();
    String txt = ler(codigo < 300 ? h.getInputStream() : h.getErrorStream());
    h.disconnect();
    if (codigo >= 300) throw new Exception("não consegui ler " + caminho + " (" + codigo + ")");
    return txt;
  }

  private static String ler(InputStream is) throws Exception {
    if (is == null) return "";
    StringBuilder sb = new StringBuilder();
    try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
      char[] buf = new char[8192];
      int n;
      while ((n = br.read(buf)) > 0) sb.append(buf, 0, n);
    }
    return sb.toString();
  }

  private static String curto(String s, int max) {
    s = s.replace('\n', ' ').trim();
    return s.length() > max ? s.substring(0, max) + "…" : s;
  }

  // =====================================================================
  // Avisos
  // =====================================================================
  private static void progresso(Context c, String texto) {
    etapa = texto;
    notificar(c, "ULTRON evoluindo…", texto + ".", false, null);
  }

  private static void avisar(Context c, String texto, boolean falar) {
    notificar(c, "ULTRON", texto, true, null);
    if (falar) falar(c, texto);
  }

  /** Terminou bem: avisa e já oferece a instalação. */
  private static void concluir(Context c, String texto) {
    Activity a = tela.get();
    if (a != null && !a.isFinishing() && !a.isDestroyed()) {
      a.runOnUiThread(() -> Atualizador.verificar(a, true, t -> falar(a, t)));
    }
    notificar(c, "ULTRON evoluiu", texto, true, "procura atualização");
    falar(c, texto);
  }

  private static void falar(Context c, String texto) {
    try {
      if (Voz.ativa(c)) Voz.falar(c, texto, () -> { }, motivo -> { });
    } catch (Exception ignorado) {
      // fica só a notificação
    }
  }

  private static void notificar(Context c, String titulo, String texto, boolean fim, String pedido) {
    try {
      NotificationManager nm = c.getSystemService(NotificationManager.class);
      if (nm == null) return;
      nm.createNotificationChannel(new NotificationChannel("evolucao", "Evolução do ULTRON", NotificationManager.IMPORTANCE_DEFAULT));
      Intent i = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
      if (pedido != null) i.putExtra("pedido", pedido);
      PendingIntent pi = PendingIntent.getActivity(c, 7, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
      Notification n = new Notification.Builder(c, "evolucao")
          .setSmallIcon(android.R.drawable.stat_notify_sync)
          .setContentTitle(titulo)
          .setContentText(texto)
          .setStyle(new Notification.BigTextStyle().bigText(texto))
          .setContentIntent(pi)
          .setOngoing(!fim)
          .setAutoCancel(fim)
          .setOnlyAlertOnce(!fim)
          .build();
      nm.notify(NOTIF, n);
    } catch (Exception ignorado) {
      // sem notificação
    }
  }
}
