package com.ultron.app;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

// O ULTRON cria arquivos: planilhas do Excel (qualquer tipo) e sites. O Gemini só desenha o conteúdo;
// o arquivo é montado aqui no celular, salvo em Downloads/ULTRON e aberto no app certo.
public class Criador {
  private static final Locale BR = new Locale("pt", "BR");
  private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
  private static final Pattern MEUS_GASTOS = Pattern.compile("\\b(planilha|tabela|excel)\\b.*\\bgastos\\b");

  private static final String PEDIDO_PLANILHA = "Você cria planilhas do Excel. Responda SÓ com JSON neste formato: "
      + "{\"arquivo\":\"nome-curto-sem-espacos\",\"abas\":[{\"nome\":\"Nome da aba\",\"formatos\":{\"C\":\"moeda\",\"D\":\"porcentagem\"},"
      + "\"linhas\":[[\"Cabeçalho 1\",\"Cabeçalho 2\"],[\"texto\",12.5]]}]}. Regras: a primeira linha de cada aba é o cabeçalho. "
      + "Números como número JSON, com ponto decimal, sem R$ e sem separador de milhar. Porcentagem como fração (0.15). "
      + "Fórmulas como texto começando com =, com nomes de função em INGLÊS e argumentos separados por vírgula "
      + "(=SUM(B2:B10), =AVERAGE(C2:C9), =IF(D2>0,\"Pago\",\"Pendente\"), =B2*C2), com referências do Excel corretas. "
      + "Use \"formatos\" para colunas de dinheiro (moeda) e de porcentagem. Coloque linha de TOTAL com fórmulas quando fizer "
      + "sentido. Se o pedido não trouxer dados, crie a estrutura com algumas linhas de exemplo realistas. "
      + "No máximo 5 abas e 200 linhas por aba. Textos em português do Brasil.";
  private static final String PEDIDO_SITE = "Você é um web designer excelente. Escreva UM arquivo HTML completo e autocontido "
      + "(CSS e JavaScript dentro do próprio arquivo), moderno, bonito, responsivo e pensado primeiro para celular, em "
      + "português do Brasil. Não use arquivos externos, exceto Google Fonts e imagens de https://picsum.photos. "
      + "Para WhatsApp, use links https://wa.me/. Não invente dados pessoais reais; use exemplos claros quando faltar "
      + "informação. Responda SÓ com o HTML, começando em <!DOCTYPE html>.";

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("criador", Context.MODE_PRIVATE);
  }

  // ---------- sem Gemini ----------
  /** "faz uma planilha dos meus gastos" usa os dados que já estão no celular. */
  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala);
    if (!MEUS_GASTOS.matcher(t).find() || !t.matches(".*\\b(meus|minhas|meu|do mes|deste mes|desse mes)\\b.*")) return null;
    try {
      JSONArray linhas = new JSONArray().put(new JSONArray().put("Data").put("Tipo").put("Valor").put("Banco").put("Descrição"));
      String tudo = c.getSharedPreferences("jarvis", Context.MODE_PRIVATE).getString("financas", "");
      java.util.Calendar k = java.util.Calendar.getInstance();
      k.set(java.util.Calendar.DAY_OF_MONTH, 1);
      k.set(java.util.Calendar.HOUR_OF_DAY, 0);
      long inicio = k.getTimeInMillis();
      SimpleDateFormat f = new SimpleDateFormat("dd/MM HH:mm", BR);
      for (String linha : tudo.split("\n")) {
        String[] p = linha.split("\t");
        if (p.length < 5 || Long.parseLong(p[0]) < inicio) continue;
        linhas.put(new JSONArray().put(f.format(new Date(Long.parseLong(p[0])))).put(p[1].equals("-") ? "Gasto" : "Entrada")
            .put(Long.parseLong(p[2]) / 100.0).put(p[3]).put(p[4]));
      }
      int n = linhas.length();
      if (n == 1) return "Ainda não tenho gastos deste mês anotados, chefe. Eles vêm das notificações dos bancos.";
      linhas.put(new JSONArray());
      linhas.put(new JSONArray().put("TOTAL GASTOS").put("").put("=SUMIF(B2:B" + n + ",\"Gasto\",C2:C" + n + ")"));
      linhas.put(new JSONArray().put("TOTAL ENTRADAS").put("").put("=SUMIF(B2:B" + n + ",\"Entrada\",C2:C" + n + ")"));
      linhas.put(new JSONArray().put("SALDO").put("").put("=C" + (n + 3) + "-C" + (n + 2)));
      JSONObject p = new JSONObject().put("arquivo", "gastos-" + new SimpleDateFormat("MM-yyyy", BR).format(new Date()))
          .put("abas", new JSONArray().put(new JSONObject().put("nome", "Gastos do mês")
              .put("formatos", new JSONObject().put("C", "moeda")).put("linhas", linhas)));
      return entregarPlanilha(c, p) + " Montei sem gastar o Gemini.";
    } catch (Exception e) {
      return "Não consegui montar a planilha dos gastos, chefe.";
    }
  }

  // ---------- com Gemini ----------
  static String planilha(Context c, String chave, String pedido, boolean editar) {
    try {
      String base = editar ? prefs(c).getString("planilha", null) : null;
      if (editar && base == null) return "não há planilha anterior para editar; crie uma nova";
      String texto = editar ? "Planilha atual (JSON):\n" + base + "\n\nAltere conforme o pedido e devolva o JSON completo: " + pedido
          : pedido;
      String r = Agente.gerar(chave, PEDIDO_PLANILHA, texto, true, 12000);
      JSONObject p = new JSONObject(r.substring(r.indexOf('{'), r.lastIndexOf('}') + 1));
      return entregarPlanilha(c, p);
    } catch (Agente.Falha f) {
      return f.codigo == 429 ? "limite grátis do Gemini atingido por agora; tente mais tarde" : "erro: " + f.getMessage();
    } catch (Exception e) {
      return "não consegui montar a planilha (" + e.getMessage() + ")";
    }
  }

  static String site(Context c, String chave, String pedido, boolean editar) {
    try {
      File ultimo = new File(c.getFilesDir(), "ultimo_site.html");
      String base = editar && ultimo.exists() ? new String(ler(ultimo), StandardCharsets.UTF_8) : null;
      if (editar && base == null) return "não há site anterior para editar; crie um novo";
      String texto = editar ? "Site atual:\n" + base + "\n\nAltere conforme o pedido e devolva o HTML completo: " + pedido : pedido;
      String html = Agente.gerar(chave, PEDIDO_SITE, texto, false, 30000);
      int ini = html.toLowerCase(Locale.ROOT).indexOf("<!doctype");
      if (ini < 0) ini = html.toLowerCase(Locale.ROOT).indexOf("<html");
      int fim = html.toLowerCase(Locale.ROOT).lastIndexOf("</html>");
      if (ini < 0 || fim < 0) return "o Gemini não devolveu um site válido; tente de novo";
      html = html.substring(ini, fim + 7);
      byte[] b = html.getBytes(StandardCharsets.UTF_8);
      try (FileOutputStream fo = new FileOutputStream(ultimo)) {
        fo.write(b);
      }
      String nome = (editar ? prefs(c).getString("site", "site") : nomeArquivo(pedido)) + ".html";
      prefs(c).edit().putString("site", nome.replace(".html", "")).apply();
      Uri u = salvar(c, nome, "text/html", b);
      abrir(c, u, "text/html");
      return "site " + (editar ? "atualizado" : "criado") + ", salvo em Downloads/ULTRON/" + nome + " e aberto no navegador";
    } catch (Agente.Falha f) {
      return f.codigo == 429 ? "limite grátis do Gemini atingido por agora; tente mais tarde" : "erro: " + f.getMessage();
    } catch (Exception e) {
      return "não consegui montar o site (" + e.getMessage() + ")";
    }
  }

  private static String nomeArquivo(String pedido) {
    String s = Abridor.normalizar(pedido).replaceAll("\\b(cria|crie|criar|faz|faca|fazer|um|uma|site|pagina|para|pra|de|do|da|com)\\b", " ")
        .replaceAll("[^a-z0-9 ]", "").trim().replaceAll("\\s+", "-");
    if (s.length() > 30) s = s.substring(0, 30).replaceAll("-$", "");
    return s.isEmpty() ? "site-" + new SimpleDateFormat("ddMM-HHmm", BR).format(new Date()) : s;
  }

  // ---------- planilha: JSON -> .xlsx ----------
  private static String entregarPlanilha(Context c, JSONObject p) throws Exception {
    JSONArray abas = p.getJSONArray("abas");
    if (abas.length() == 0) throw new Exception("planilha vazia");
    prefs(c).edit().putString("planilha", p.toString()).apply();
    String nome = p.optString("arquivo", "planilha").replaceAll("[^A-Za-z0-9._-]", "-");
    if (nome.isEmpty()) nome = "planilha";
    Uri u = salvar(c, nome + ".xlsx", XLSX, xlsx(abas));
    abrir(c, u, XLSX);
    int linhas = 0;
    for (int i = 0; i < abas.length(); i++) linhas += abas.getJSONObject(i).getJSONArray("linhas").length();
    return "Planilha " + nome + " pronta: " + abas.length() + (abas.length() == 1 ? " aba, " : " abas, ") + linhas
        + " linhas. Salvei em Downloads/ULTRON e abri para você, chefe.";
  }

  static byte[] xlsx(JSONArray abas) throws Exception {
    ByteArrayOutputStream bo = new ByteArrayOutputStream();
    try (ZipOutputStream z = new ZipOutputStream(bo)) {
      String ns = "xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"";
      String rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
      StringBuilder tipos = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
          + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
          + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
          + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
          + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
          + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
      StringBuilder livro = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><workbook " + ns
          + " xmlns:r=\"" + rel + "\"><sheets>");
      StringBuilder rels = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
          + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
      int total = Math.min(abas.length(), 5);
      for (int i = 1; i <= total; i++) {
        JSONObject aba = abas.getJSONObject(i - 1);
        String nome = aba.optString("nome", "Aba " + i).replaceAll("[\\[\\]:*?/\\\\]", " ").trim();
        if (nome.isEmpty()) nome = "Aba " + i;
        if (nome.length() > 31) nome = nome.substring(0, 31);
        tipos.append("<Override PartName=\"/xl/worksheets/sheet").append(i)
            .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
        livro.append("<sheet name=\"").append(esc(nome)).append("\" sheetId=\"").append(i).append("\" r:id=\"rId").append(i).append("\"/>");
        rels.append("<Relationship Id=\"rId").append(i).append("\" Type=\"").append(rel)
            .append("/worksheet\" Target=\"worksheets/sheet").append(i).append(".xml\"/>");
        arquivo(z, "xl/worksheets/sheet" + i + ".xml", folha(aba, ns));
      }
      rels.append("<Relationship Id=\"rId").append(total + 1).append("\" Type=\"").append(rel)
          .append("/styles\" Target=\"styles.xml\"/></Relationships>");
      arquivo(z, "[Content_Types].xml", tipos + "</Types>");
      arquivo(z, "_rels/.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
          + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
          + "<Relationship Id=\"rId1\" Type=\"" + rel + "/officeDocument\" Target=\"xl/workbook.xml\"/></Relationships>");
      arquivo(z, "xl/workbook.xml", livro + "</sheets></workbook>");
      arquivo(z, "xl/_rels/workbook.xml.rels", rels.toString());
      arquivo(z, "xl/styles.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><styleSheet " + ns + ">"
          + "<numFmts count=\"1\"><numFmt numFmtId=\"164\" formatCode=\"&quot;R$&quot;\\ #,##0.00\"/></numFmts>"
          + "<fonts count=\"2\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font>"
          + "<font><b/><sz val=\"11\"/><color rgb=\"FFFFFFFF\"/><name val=\"Calibri\"/></font></fonts>"
          + "<fills count=\"3\"><fill><patternFill patternType=\"none\"/></fill><fill><patternFill patternType=\"gray125\"/></fill>"
          + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FFB3261E\"/><bgColor indexed=\"64\"/></patternFill></fill></fills>"
          + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
          + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
          + "<cellXfs count=\"4\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
          + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\"/>"
          + "<xf numFmtId=\"164\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/>"
          + "<xf numFmtId=\"10\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\" applyNumberFormat=\"1\"/></cellXfs>"
          + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles></styleSheet>");
    }
    return bo.toByteArray();
  }

  private static String folha(JSONObject aba, String ns) throws Exception {
    JSONArray linhas = aba.getJSONArray("linhas");
    JSONObject formatos = aba.optJSONObject("formatos");
    int colunas = 0;
    for (int r = 0; r < linhas.length() && r < 200; r++) colunas = Math.max(colunas, linhas.getJSONArray(r).length());
    int[] largura = new int[Math.max(colunas, 1)];
    StringBuilder dados = new StringBuilder();
    for (int r = 0; r < linhas.length() && r < 200; r++) {
      JSONArray l = linhas.getJSONArray(r);
      dados.append("<row r=\"").append(r + 1).append("\">");
      for (int col = 0; col < l.length(); col++) {
        Object v = l.get(col);
        String ref = letra(col) + (r + 1);
        String fmt = formatos == null ? "" : formatos.optString(letra(col), "");
        int estilo = r == 0 ? 1 : fmt.startsWith("moeda") ? 2 : fmt.startsWith("porcent") ? 3 : 0;
        String s = v == JSONObject.NULL ? "" : String.valueOf(v);
        largura[col] = Math.max(largura[col], s.startsWith("=") ? 12 : s.length());
        if (s.isEmpty()) continue;
        dados.append("<c r=\"").append(ref).append("\"").append(estilo > 0 ? " s=\"" + estilo + "\"" : "");
        if (r > 0 && s.startsWith("=")) {
          dados.append("><f>").append(esc(s.substring(1))).append("</f></c>");
        } else if (r > 0 && (v instanceof Number || s.matches("-?\\d+(\\.\\d+)?"))) {
          dados.append("><v>").append(s).append("</v></c>");
        } else {
          dados.append(" t=\"inlineStr\"><is><t xml:space=\"preserve\">").append(esc(s)).append("</t></is></c>");
        }
      }
      dados.append("</row>");
    }
    StringBuilder cols = new StringBuilder("<cols>");
    for (int i = 0; i < largura.length; i++) {
      int w = Math.max(10, Math.min(45, largura[i] + 3));
      cols.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1).append("\" width=\"").append(w)
          .append("\" customWidth=\"1\"/>");
    }
    return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><worksheet " + ns + ">"
        + "<sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/>"
        + "</sheetView></sheetViews>" + cols + "</cols><sheetData>" + dados + "</sheetData></worksheet>";
  }

  static String letra(int col) {
    String s = "";
    for (col++; col > 0; col = (col - 1) / 26) s = (char) ('A' + (col - 1) % 26) + s;
    return s;
  }

  private static String esc(String s) {
    return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        .replaceAll("[\\x00-\\x08\\x0B\\x0C\\x0E-\\x1F]", "");
  }

  private static void arquivo(ZipOutputStream z, String nome, String conteudo) throws Exception {
    z.putNextEntry(new ZipEntry(nome));
    z.write(conteudo.getBytes(StandardCharsets.UTF_8));
    z.closeEntry();
  }

  // ---------- salvar e abrir ----------
  private static Uri salvar(Context c, String nome, String tipo, byte[] dados) throws Exception {
    if (Build.VERSION.SDK_INT >= 29) {
      ContentValues v = new ContentValues();
      v.put(MediaStore.MediaColumns.DISPLAY_NAME, nome);
      v.put(MediaStore.MediaColumns.MIME_TYPE, tipo);
      v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/ULTRON");
      Uri u = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
      if (u == null) throw new Exception("sem acesso aos Downloads");
      try (OutputStream os = c.getContentResolver().openOutputStream(u)) {
        os.write(dados);
      }
      return u;
    }
    File pasta = new File(c.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "ULTRON");
    pasta.mkdirs();
    try (FileOutputStream fo = new FileOutputStream(new File(pasta, nome))) {
      fo.write(dados);
    }
    return null; // Android antigo: fica salvo, mas não dá para abrir direto
  }

  private static void abrir(Context c, Uri u, String tipo) {
    if (u == null) return;
    try {
      c.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(u, tipo)
          .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK));
    } catch (Exception e) {
      // sem app para abrir (ex.: nenhum app de planilha): o arquivo continua salvo nos Downloads
    }
  }

  private static byte[] ler(File f) throws Exception {
    try (java.io.FileInputStream fi = new java.io.FileInputStream(f)) {
      ByteArrayOutputStream bo = new ByteArrayOutputStream();
      byte[] buf = new byte[8192];
      int n;
      while ((n = fi.read(buf)) > 0) bo.write(buf, 0, n);
      return bo.toByteArray();
    }
  }
}
