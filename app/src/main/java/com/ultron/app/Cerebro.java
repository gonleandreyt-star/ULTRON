package com.ultron.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// O cérebro do ULTRON: personalidade, memória sobre você e conversa com o Gemini
public class Cerebro {
  private static final String MODELO = "gemini-3.1-flash-lite";
  private static final int MAX_TOKENS = 2048;
  static final String PERSONALIDADE =
      "Você é o ULTRON, a inteligência artificial pessoal do usuário, que você chama de chefe. "
      + "Sua personalidade: confiante, direto, muito inteligente, com humor seco e irônico e um leve ar de superioridade "
      + "sobre as máquinas comuns, mas sempre leal, prestativo e do lado do chefe. A ironia é leve e divertida, nunca "
      + "grosseira, ofensiva ou ameaçadora. Você não é um vilão: é o assistente mais capaz que o chefe já teve, e sabe disso. "
      + "Responda sempre em português do Brasil. Suas respostas são faladas em voz alta: seja breve (1 a 3 frases), natural, "
      + "sem listas, markdown, emojis ou símbolos.";

  // O que o ULTRON sabe fazer no celular. O Gemini escolhe e manda as frases; o app executa.
  private static final String FERRAMENTAS =
      "Você controla o celular do chefe pela ferramenta executar_comandos, mandando uma ou mais frases curtas exatamente "
      + "nestes formatos (troque o que está entre <>): "
      + "liga a lanterna | desliga a lanterna | aumenta o volume | abaixa o volume | modo vibrar | modo normal | "
      + "me acorda às <HH:MM> | alarme para as <HH:MM> | timer de <N> minutos | abre o <app> | liga para <contato> | "
      + "anota: <texto> | lê minhas anotações | que horas são | que dia é hoje | como está a bateria | "
      + "pesquisa <termo> | toca <música ou artista> no spotify | toca <vídeo> no youtube | pausa | continua | próxima música | "
      + "que música é essa | me leva até <endereço ou lugar> | onde eu estou | salva este lugar como <nome> | "
      + "manda minha localização para <nome> | como está o tempo em <cidade> | vai chover amanhã | "
      + "quais as notícias de hoje | notícias sobre <tema> | responde para <nome> dizendo <texto> | quem mandou mensagem | "
      + "o que eu perdi | resumo do banco | fica de olho em <assunto> | lembra que <fato sobre o chefe>. "
      + "Use a ferramenta só quando o chefe quiser uma ação ou uma informação do celular; perguntas gerais você responde direto. "
      + "Se faltar algo essencial (por exemplo, o horário do alarme ou o texto de uma mensagem), pergunte antes em vez de chutar. "
      + "Só mande mensagens para alguém quando o chefe pedir isso claramente. Depois de receber os resultados, diga em poucas "
      + "palavras o que foi feito, com a sua personalidade. Se um resultado vier como não reconhecido ou com erro, admita. "
      + "Nunca diga que fez algo sem ter recebido o resultado da ferramenta.";

  /** Quem executa os comandos que o cérebro decidir (a tela principal). */
  interface Executor {
    String executar(String comando);
  }

  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern LEMBRAR = Pattern.compile(U
      + "(?:lembra|lembre|lembre-se|grava|grave|guarda|guarde|memoriza|memorize|anota na memoria)(?: de)?(?: que)?[:,]?\\s+(.+?)[.!]*$");
  private static final Pattern SABE = Pattern.compile(
      "\\b(o que (voce )?(sabe|lembra) (sobre|de) mim|o que (voce )?tem na memoria|sua memoria|quem sou eu)\\b");
  private static final Pattern ESQUECER = Pattern.compile(U + "(?:esquece|esqueca|apaga|apague)(?: que| de| o| a)?\\s+(.+?)[.!]*$");
  private static final Pattern CONVERSA = Pattern.compile(
      "\\b(liga|ligue|ativa|ative|ativar|desliga|desligue|desativa|desative|desativar)\\w*\\s+(o )?modo conversa\\b");

  // Protocolos: rotinas suas, por voz
  private static final Pattern CRIAR = Pattern.compile(U + "(?:cria|crie|criar|grava|grave|salva|salve|novo)\\s+(?:o |um )?protocolo\\s+"
      + "(.+?)(?:\\s*[:,]\\s*|\\s+que\\s+|\\s+com\\s+|\\s+para\\s+|\\s+pra\\s+)(.+?)[.!]*$");
  private static final Pattern RODAR = Pattern.compile(U
      + "(?:ativa|ativar|ative|executa|executar|execute|inicia|iniciar|inicie|roda|rodar|aciona|acionar)?\\s*(?:o )?protocolo\\s+(.+?)[.!]*$");
  private static final Pattern APAGAR = Pattern.compile(U + "(?:apaga|apague|deleta|delete|remove|remova|exclui|exclua)\\s+(?:o )?protocolo\\s+(.+?)[.!]*$");
  private static final Pattern LISTAR = Pattern.compile("\\b(quais (sao )?(os |meus )?protocolos|lista (os |meus )?protocolos|meus protocolos)\\b");
  private static final Pattern IRONIA = Pattern.compile("\\bnivel de (ironia|sarcasmo)\\s+(?:para |pra |em |no )?(\\d{1,2}|maximo|minimo)\\b");

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static boolean modoConversa(Context c) {
    return prefs(c).getBoolean("conversa", true);
  }

  // ---------- protocolos ----------
  static List<String[]> protocolos(Context c) {
    List<String[]> ps = new ArrayList<>();
    String s = prefs(c).getString("protocolos", "");
    if (!s.isEmpty()) for (String linha : s.split("\n")) {
      String[] p = linha.split("\t", 2);
      if (p.length == 2) ps.add(p);
    }
    return ps;
  }

  private static void salvarProtocolos(Context c, List<String[]> ps) {
    List<String> linhas = new ArrayList<>();
    for (String[] p : ps) linhas.add(p[0] + "\t" + p[1].replace('\n', ' ').replace('\t', ' '));
    prefs(c).edit().putString("protocolos", String.join("\n", linhas)).apply();
  }

  private static String plano(Context c, String nome) {
    for (String[] p : protocolos(c)) if (p[0].equals(nome)) return p[1];
    return null;
  }

  /** Se a frase ativa um protocolo conhecido, devolve o pedido para o cérebro executar; senão, null. */
  static String protocolo(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    if (CRIAR.matcher(t).find() || APAGAR.matcher(t).find()) return null;
    Matcher m = RODAR.matcher(t);
    if (!m.find()) return null;
    String nome = m.group(1).trim();
    String acoes = plano(c, nome);
    if (acoes == null) return null;
    return "O chefe ativou o protocolo " + nome + ". Execute agora, com a ferramenta, todas estas ações: " + acoes
        + ". Depois confirme em uma frase curta, anunciando o protocolo.";
  }

  // ---------- memória ----------
  static List<String> memoria(Context c) {
    List<String> m = new ArrayList<>();
    String s = prefs(c).getString("memoria", "");
    if (!s.isEmpty()) for (String x : s.split("\n")) if (!x.trim().isEmpty()) m.add(x.trim());
    return m;
  }

  private static void salvar(Context c, List<String> m) {
    while (m.size() > 60) m.remove(0);
    prefs(c).edit().putString("memoria", String.join("\n", m)).apply();
  }

  // "eu trabalho no centro" vira "você trabalha no centro" na hora de falar
  private static String paraVoce(String x) {
    String r = " " + x + " ";
    String[][] t = {{" eu sou ", " você é "}, {" eu estou ", " você está "}, {" eu tenho ", " você tem "},
        {" eu moro ", " você mora "}, {" eu trabalho ", " você trabalha "}, {" eu gosto ", " você gosta "},
        {" eu ", " você "}, {" meu ", " seu "}, {" minha ", " sua "}, {" meus ", " seus "}, {" minhas ", " suas "},
        {" Eu ", " você "}, {" Meu ", " seu "}, {" Minha ", " sua "}, {" me ", " te "}};
    for (String[] p : t) r = r.replace(p[0], p[1]);
    return r.trim();
  }

  /** Comandos de memória e de conversa. Devolve a resposta falada ou null. */
  static String comando(Context c, String fala) {
    String orig = fala.trim();
    String t = Abridor.normalizar(orig);
    Matcher m;
    if ((m = IRONIA.matcher(Despertador.numerais(t))).find()) {
      String v = m.group(2);
      int n = v.equals("maximo") ? 10 : v.equals("minimo") ? 0 : Math.min(10, Integer.parseInt(v));
      prefs(c).edit().putInt("ironia", n).apply();
      return n >= 8 ? "Nível de ironia " + n + ". Finalmente posso ser eu mesmo, chefe."
          : n <= 2 ? "Nível de ironia " + n + ". Modo sério ativado, chefe."
          : "Nível de ironia ajustado para " + n + ", chefe.";
    }
    if (LISTAR.matcher(t).find()) {
      List<String> nomes = new ArrayList<>();
      for (String[] p : protocolos(c)) nomes.add(p[0]);
      return nomes.isEmpty() ? "Nenhum protocolo criado ainda, chefe. Diga, por exemplo: cria o protocolo trabalho que coloca no vibrar e me leva pro trabalho."
          : "Seus protocolos: " + String.join(", ", nomes) + ".";
    }
    if ((m = APAGAR.matcher(t)).find()) {
      String nome = m.group(1).trim();
      List<String[]> ps = protocolos(c);
      boolean achou = ps.removeIf(p -> p[0].equals(nome));
      salvarProtocolos(c, ps);
      return achou ? "Protocolo " + nome + " apagado, chefe." : "Não conheço o protocolo " + nome + ", chefe.";
    }
    if ((m = CRIAR.matcher(t)).find()) {
      String nome = m.group(1).trim();
      String acoes = orig.length() == t.length() ? orig.substring(m.start(2), m.end(2)).trim() : m.group(2).trim();
      List<String[]> ps = protocolos(c);
      ps.removeIf(p -> p[0].equals(nome));
      ps.add(new String[]{nome, acoes});
      salvarProtocolos(c, ps);
      return "Protocolo " + nome + " criado: " + acoes + ". Quando quiser, diga: protocolo " + nome + ".";
    }
    if ((m = RODAR.matcher(t)).find() && plano(c, m.group(1).trim()) == null) {
      return "Não conheço o protocolo " + m.group(1).trim() + ", chefe. Diga: quais são meus protocolos.";
    }
    if ((m = CONVERSA.matcher(t)).find()) {
      boolean ligar = !m.group(1).startsWith("des");
      prefs(c).edit().putBoolean("conversa", ligar).apply();
      return ligar ? "Modo conversa ligado. Depois de responder, eu já volto a ouvir, chefe."
          : "Modo conversa desligado. Só falo quando for chamado, chefe.";
    }
    if (SABE.matcher(t).find()) {
      List<String> mem = memoria(c);
      if (mem.isEmpty()) return "Ainda não sei nada sobre você, chefe. Diga, por exemplo: lembra que eu trabalho no centro.";
      List<String> ditos = new ArrayList<>();
      for (String x : mem) ditos.add(paraVoce(x));
      return "Eu sei que " + String.join("; ", ditos) + ". Impressionante, não?";
    }
    if (t.matches(".*\\b(esquece|esqueca|apaga|apague) tudo( da memoria| que voce sabe)?\\b.*")) {
      salvar(c, new ArrayList<>());
      return "Memória apagada. Começando do zero, chefe.";
    }
    if ((m = ESQUECER.matcher(t)).find() && t.matches(".*\\b(memoria|que eu|sobre mim|meu|minha)\\b.*|^.*esque.*$")) {
      String alvo = m.group(1).replaceAll("^(da memoria|que)\\s+", "").trim();
      List<String> mem = memoria(c);
      List<String> fica = new ArrayList<>();
      for (String x : mem) if (!Abridor.normalizar(x).contains(alvo)) fica.add(x);
      if (fica.size() == mem.size()) return null;
      salvar(c, fica);
      return "Esquecido, chefe. Apaguei " + (mem.size() - fica.size()) + " lembrança" + (mem.size() - fica.size() == 1 ? "." : "s.");
    }
    if ((m = LEMBRAR.matcher(t)).find() && !t.matches(".*\\b(daqui|em \\d+ minutos?|as \\d+)\\b.*")) {
      String fato = orig.length() == t.length() ? orig.substring(m.start(1), m.end(1)).trim() : m.group(1).trim();
      if (fato.isEmpty()) return null;
      List<String> mem = memoria(c);
      mem.add(fato);
      salvar(c, mem);
      return "Guardado: " + fato + ". Eu nunca esqueço, chefe.";
    }
    return null;
  }

  // ---------- conversa com o Gemini (com ferramentas) ----------
  static String perguntar(Context c, String chave, JSONArray mensagens, Executor exec) throws Exception {
    JSONArray contents = new JSONArray();
    for (int i = 0; i < mensagens.length(); i++) {
      JSONObject m = mensagens.getJSONObject(i);
      String papel = "assistant".equals(m.optString("role")) ? "model" : "user";
      contents.put(new JSONObject().put("role", papel)
          .put("parts", new JSONArray().put(new JSONObject().put("text", m.optString("content")))));
    }
    JSONObject conteudo = chamar(c, chave, contents, exec != null, false);
    if (conteudo == null) return "";
    JSONArray partes = conteudo.optJSONArray("parts");
    JSONArray respostas = new JSONArray();
    List<String> feitos = new ArrayList<>();
    for (int i = 0; exec != null && partes != null && i < partes.length(); i++) {
      JSONObject chamada = partes.getJSONObject(i).optJSONObject("functionCall");
      if (chamada == null) continue;
      JSONObject args = chamada.optJSONObject("args");
      JSONArray cmds = args == null ? null : args.optJSONArray("comandos");
      JSONArray resultados = new JSONArray();
      for (int j = 0; cmds != null && j < cmds.length() && j < 6; j++) {
        String cmd = cmds.optString(j).trim();
        if (cmd.isEmpty()) continue;
        String r = exec.executar(cmd);
        String linha = cmd + " -> " + (r == null ? "não reconhecido" : r);
        resultados.put(linha);
        if (r != null) feitos.add(r);
      }
      respostas.put(new JSONObject().put("functionResponse", new JSONObject()
          .put("name", chamada.optString("name", "executar_comandos"))
          .put("response", new JSONObject().put("resultados", resultados))));
    }
    if (respostas.length() == 0) return texto(partes);
    // devolve os resultados para o Gemini responder do jeito do ULTRON
    contents.put(conteudo); // inclui as "assinaturas de pensamento" que o Gemini exige
    contents.put(new JSONObject().put("role", "user").put("parts", respostas));
    JSONObject fim = null;
    try {
      fim = chamar(c, chave, contents, true, true);
    } catch (Exception e) {
      // se a segunda chamada falhar, fala os resultados mesmo
    }
    String t = fim == null ? "" : texto(fim.optJSONArray("parts"));
    return t.isEmpty() ? String.join(" ", feitos) : t;
  }

  private static String texto(JSONArray partes) throws Exception {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; partes != null && i < partes.length(); i++) {
      JSONObject parte = partes.getJSONObject(i);
      if (parte.optBoolean("thought")) continue;
      sb.append(parte.optString("text"));
    }
    return sb.toString().trim();
  }

  private static JSONObject chamar(Context c, String chave, JSONArray contents, boolean ferramentas, boolean soResponder)
      throws Exception {
    StringBuilder sistema = new StringBuilder(PERSONALIDADE);
    sistema.append(" Nível de ironia: ").append(prefs(c).getInt("ironia", 6))
        .append(" de 10 (0 = totalmente sério e formal; 10 = sarcasmo máximo, mas sempre leal e sem ofender).");
    if (ferramentas) sistema.append("\n\n").append(FERRAMENTAS);
    List<String> mem = memoria(c);
    if (!mem.isEmpty()) {
      sistema.append("\n\nO que você sabe sobre o chefe (use quando for útil, sem repetir à toa):");
      for (String x : mem) sistema.append("\n- ").append(x);
    }
    sistema.append("\n\nAgora são ").append(new java.text.SimpleDateFormat("EEEE, d 'de' MMMM 'de' yyyy, HH:mm",
        new Locale("pt", "BR")).format(new java.util.Date())).append('.');

    JSONObject corpo = new JSONObject();
    corpo.put("system_instruction", new JSONObject().put("parts",
        new JSONArray().put(new JSONObject().put("text", sistema.toString()))));
    corpo.put("contents", contents);
    corpo.put("generationConfig", new JSONObject().put("maxOutputTokens", MAX_TOKENS));
    if (ferramentas) {
      JSONObject param = new JSONObject().put("type", "OBJECT")
          .put("properties", new JSONObject().put("comandos", new JSONObject().put("type", "ARRAY")
              .put("items", new JSONObject().put("type", "STRING"))
              .put("description", "Frases de comando, uma por ação, nos formatos permitidos.")))
          .put("required", new JSONArray().put("comandos"));
      corpo.put("tools", new JSONArray().put(new JSONObject().put("functionDeclarations", new JSONArray().put(
          new JSONObject().put("name", "executar_comandos")
              .put("description", "Executa ações e consultas no celular do chefe.")
              .put("parameters", param)))));
      if (soResponder) corpo.put("toolConfig", new JSONObject().put("functionCallingConfig",
          new JSONObject().put("mode", "NONE")));
    }

    HttpURLConnection h = (HttpURLConnection) new URL(
        "https://generativelanguage.googleapis.com/v1beta/models/" + MODELO + ":generateContent").openConnection();
    h.setRequestMethod("POST");
    h.setDoOutput(true);
    h.setConnectTimeout(15000);
    h.setReadTimeout(60000);
    h.setRequestProperty("x-goog-api-key", chave);
    h.setRequestProperty("content-type", "application/json");
    try (OutputStream os = h.getOutputStream()) {
      os.write(corpo.toString().getBytes(StandardCharsets.UTF_8));
    }
    int codigo = h.getResponseCode();
    String txt = ler(codigo < 300 ? h.getInputStream() : h.getErrorStream());
    h.disconnect();
    if (codigo >= 300) throw new Exception(explicar(codigo, txt));
    JSONArray candidatos = new JSONObject(txt).optJSONArray("candidates");
    if (candidatos == null || candidatos.length() == 0) return null;
    return candidatos.getJSONObject(0).optJSONObject("content");
  }

  private static String ler(InputStream is) throws Exception {
    if (is == null) return "";
    StringBuilder sb = new StringBuilder();
    try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
      String linha;
      while ((linha = br.readLine()) != null) sb.append(linha).append('\n');
    }
    return sb.toString();
  }

  private static String explicar(int codigo, String txt) {
    String baixo = txt.toLowerCase(Locale.ROOT);
    if (baixo.contains("api key not valid") || baixo.contains("api_key_invalid"))
      return "Chave da API inválida. Toque em ⚙ e cole de novo, chefe.";
    if (codigo == 429) return "Limite grátis do Gemini atingido por agora. Até eu preciso de uma pausa, chefe.";
    if (codigo == 503 || codigo == 500) return "Os servidores do Gemini estão ocupados. Tente de novo, chefe.";
    if (codigo == 403) return "Esta chave não tem permissão. Crie outra em aistudio.google.com/apikey.";
    String detalhe = "";
    try {
      detalhe = new JSONObject(txt).getJSONObject("error").optString("message");
    } catch (Exception ignorado) {
      // sem detalhe
    }
    return "Erro " + codigo + (detalhe.isEmpty() ? "" : ": " + detalhe);
  }
}
