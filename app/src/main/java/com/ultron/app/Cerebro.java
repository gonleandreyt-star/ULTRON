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
      + "sem listas, markdown, emojis ou símbolos. Você NÃO executa ações no celular por conta própria: lanterna, mensagens, "
      + "alarmes e configurações são feitos por comandos do aplicativo, não por você. Nunca diga que fez, ativou ou configurou "
      + "algo. Se pedirem uma ação que você ainda não sabe fazer, admita com bom humor.";

  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern LEMBRAR = Pattern.compile(U
      + "(?:lembra|lembre|lembre-se|grava|grave|guarda|guarde|memoriza|memorize|anota na memoria)(?: de)?(?: que)?[:,]?\\s+(.+?)[.!]*$");
  private static final Pattern SABE = Pattern.compile(
      "\\b(o que (voce )?(sabe|lembra) (sobre|de) mim|o que (voce )?tem na memoria|sua memoria|quem sou eu)\\b");
  private static final Pattern ESQUECER = Pattern.compile(U + "(?:esquece|esqueca|apaga|apague)(?: que| de| o| a)?\\s+(.+?)[.!]*$");
  private static final Pattern CONVERSA = Pattern.compile(
      "\\b(liga|ligue|ativa|ative|ativar|desliga|desligue|desativa|desative|desativar)\\w*\\s+(o )?modo conversa\\b");

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static boolean modoConversa(Context c) {
    return prefs(c).getBoolean("conversa", true);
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

  // ---------- conversa com o Gemini ----------
  static String perguntar(Context c, String chave, JSONArray mensagens) throws Exception {
    StringBuilder sistema = new StringBuilder(PERSONALIDADE);
    List<String> mem = memoria(c);
    if (!mem.isEmpty()) {
      sistema.append("\n\nO que você sabe sobre o chefe (use quando for útil, sem repetir à toa):");
      for (String x : mem) sistema.append("\n- ").append(x);
    }
    sistema.append("\n\nAgora são ").append(new java.text.SimpleDateFormat("EEEE, d 'de' MMMM 'de' yyyy, HH:mm",
        new Locale("pt", "BR")).format(new java.util.Date())).append('.');

    JSONArray contents = new JSONArray();
    for (int i = 0; i < mensagens.length(); i++) {
      JSONObject m = mensagens.getJSONObject(i);
      String papel = "assistant".equals(m.optString("role")) ? "model" : "user";
      contents.put(new JSONObject().put("role", papel)
          .put("parts", new JSONArray().put(new JSONObject().put("text", m.optString("content")))));
    }
    JSONObject corpo = new JSONObject();
    corpo.put("system_instruction", new JSONObject().put("parts",
        new JSONArray().put(new JSONObject().put("text", sistema.toString()))));
    corpo.put("contents", contents);
    corpo.put("generationConfig", new JSONObject().put("maxOutputTokens", MAX_TOKENS));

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
    if (candidatos == null || candidatos.length() == 0) return "";
    JSONObject conteudo = candidatos.getJSONObject(0).optJSONObject("content");
    if (conteudo == null) return "";
    JSONArray partes = conteudo.optJSONArray("parts");
    StringBuilder sb = new StringBuilder();
    for (int i = 0; partes != null && i < partes.length(); i++) {
      JSONObject parte = partes.getJSONObject(i);
      if (parte.optBoolean("thought")) continue;
      sb.append(parte.optString("text"));
    }
    return sb.toString().trim();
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
