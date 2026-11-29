package com.ultron.app;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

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

// O motor do cérebro: conversa com o Gemini e usa as ferramentas do celular em várias etapas
// (pensa → age → vê o resultado → decide o próximo passo).
public class Agente {
  private static final String MODELO = "gemini-3.1-flash-lite";
  private static final int MAX_TOKENS = 2048;
  private static final int MAX_ETAPAS = 4;

  static String perguntar(Context c, String chave, JSONArray mensagens, Cerebro.Executor exec) throws Exception {
    JSONArray contents = new JSONArray();
    for (int i = 0; i < mensagens.length(); i++) {
      JSONObject m = mensagens.getJSONObject(i);
      String papel = "assistant".equals(m.optString("role")) ? "model" : "user";
      contents.put(new JSONObject().put("role", papel)
          .put("parts", new JSONArray().put(new JSONObject().put("text", m.optString("content")))));
    }
    List<String> feitos = new ArrayList<>();
    for (int etapa = 0; etapa <= MAX_ETAPAS; etapa++) {
      JSONObject conteudo = chamar(c, chave, contents, exec != null, etapa == MAX_ETAPAS);
      if (conteudo == null) break;
      JSONArray partes = conteudo.optJSONArray("parts");
      JSONArray respostas = new JSONArray();
      for (int i = 0; exec != null && partes != null && i < partes.length(); i++) {
        JSONObject chamada = partes.getJSONObject(i).optJSONObject("functionCall");
        if (chamada == null) continue;
        String nome = chamada.optString("name");
        JSONObject args = chamada.optJSONObject("args");
        String resultado = ferramenta(c, nome, args == null ? new JSONObject() : args, exec, feitos);
        respostas.put(new JSONObject().put("functionResponse", new JSONObject().put("name", nome)
            .put("response", new JSONObject().put("resultado", resultado))));
      }
      if (respostas.length() == 0) {
        String t = texto(partes);
        return t.isEmpty() ? String.join(" ", feitos) : t;
      }
      contents.put(conteudo); // devolve com as "assinaturas de pensamento", como o Gemini exige
      contents.put(new JSONObject().put("role", "user").put("parts", respostas));
    }
    return String.join(" ", feitos);
  }

  // ---------- as ferramentas ----------
  private static String ferramenta(Context c, String nome, JSONObject a, Cerebro.Executor exec, List<String> feitos) {
    try {
      switch (nome) {
        case "executar_comandos": {
          JSONArray cmds = a.optJSONArray("comandos");
          List<String> linhas = new ArrayList<>();
          for (int j = 0; cmds != null && j < cmds.length() && j < 6; j++) {
            String cmd = cmds.optString(j).trim();
            if (cmd.isEmpty()) continue;
            String r = exec.executar(cmd);
            linhas.add(cmd + " -> " + (r == null ? "não reconhecido" : r));
            if (r != null) feitos.add(r);
          }
          return linhas.isEmpty() ? "nenhum comando recebido" : String.join(" | ", linhas);
        }
        case "consultar_financas":
          return Financas.consultar(c, a.optString("periodo", "mes"), a.optString("tipo", "tudo"));
        case "escrever_email": {
          String para = a.optString("para", "");
          Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + (para.contains("@") ? para : "")));
          i.putExtra(Intent.EXTRA_SUBJECT, a.optString("assunto", ""));
          i.putExtra(Intent.EXTRA_TEXT, a.optString("texto", ""));
          abrir(c, i);
          feitos.add("Rascunho do e-mail aberto, chefe.");
          return "rascunho aberto no app de e-mail para o chefe revisar e enviar";
        }
        case "compartilhar_texto": {
          Intent i = new Intent(Intent.ACTION_SEND);
          i.setType("text/plain");
          i.putExtra(Intent.EXTRA_TEXT, a.optString("texto", ""));
          abrir(c, Intent.createChooser(i, "Enviar com"));
          feitos.add("Texto pronto, chefe. Escolha para quem enviar.");
          return "tela de compartilhar aberta; o chefe escolhe o app e o contato";
        }
        default:
          return "ferramenta desconhecida";
      }
    } catch (Exception e) {
      return "erro ao executar: " + e.getMessage();
    }
  }

  private static void abrir(Context c, Intent i) {
    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    c.startActivity(i);
  }

  private static JSONObject funcao(String nome, String descricao, JSONObject propriedades, String... obrigatorios)
      throws Exception {
    JSONArray req = new JSONArray();
    for (String o : obrigatorios) req.put(o);
    return new JSONObject().put("name", nome).put("description", descricao)
        .put("parameters", new JSONObject().put("type", "OBJECT").put("properties", propriedades).put("required", req));
  }

  private static JSONObject campo(String tipo, String descricao) throws Exception {
    return new JSONObject().put("type", tipo).put("description", descricao);
  }

  private static JSONArray ferramentas() throws Exception {
    JSONArray f = new JSONArray();
    f.put(funcao("executar_comandos", "Executa ações e consultas no celular do chefe, nos formatos de frase permitidos.",
        new JSONObject().put("comandos", new JSONObject().put("type", "ARRAY")
            .put("items", new JSONObject().put("type", "STRING")).put("description", "Uma frase por ação.")), "comandos"));
    f.put(funcao("consultar_financas", "Soma gastos e entradas registrados das notificações dos bancos.",
        new JSONObject().put("periodo", campo("STRING", "hoje, ontem, semana, mes, 30dias ou tudo"))
            .put("tipo", campo("STRING", "gastos, entradas ou tudo")), "periodo"));
    f.put(funcao("escrever_email", "Abre um rascunho de e-mail já escrito para o chefe revisar e enviar.",
        new JSONObject().put("para", campo("STRING", "e-mail do destinatário, se o chefe disser; senão vazio"))
            .put("assunto", campo("STRING", "assunto")).put("texto", campo("STRING", "corpo completo do e-mail")),
        "assunto", "texto"));
    f.put(funcao("compartilhar_texto", "Abre a tela de compartilhar com um texto pronto (mensagem, recado, convite) "
        + "para o chefe escolher o app e o contato.", new JSONObject().put("texto", campo("STRING", "o texto pronto")), "texto"));
    return new JSONArray().put(new JSONObject().put("functionDeclarations", f));
  }

  // ---------- conversa com o Gemini ----------
  private static JSONObject chamar(Context c, String chave, JSONArray contents, boolean comFerramentas, boolean soResponder)
      throws Exception {
    JSONObject corpo = new JSONObject();
    corpo.put("system_instruction", new JSONObject().put("parts",
        new JSONArray().put(new JSONObject().put("text", Cerebro.sistema(c, comFerramentas)))));
    corpo.put("contents", contents);
    corpo.put("generationConfig", new JSONObject().put("maxOutputTokens", MAX_TOKENS));
    if (comFerramentas) {
      corpo.put("tools", ferramentas());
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

  private static String texto(JSONArray partes) throws Exception {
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
