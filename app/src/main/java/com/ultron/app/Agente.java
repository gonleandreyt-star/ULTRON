package com.ultron.app;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.Base64;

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
  private static final String RAPIDO = "gemini-3.1-flash-lite"; // dia a dia: rápido e leve
  private static final String FORTE = "gemini-3.8-flash";       // perguntas difíceis: pensa mais
  private static final String BUSCA = "gemini-2.5-flash";       // pesquisa no Google (grátis neste modelo)
  private static final java.util.regex.Pattern DIFICIL = java.util.regex.Pattern.compile(
      "\\b(explica|explique|por que|porque|como funciona|compara|diferenca|calcula|resolve|planeja|planejar|plano|"
      + "estrategia|analisa|analise|resume|resumo|escreve|escreva|redige|traduz|ensina|me ajuda a|conselho|devo|"
      + "vale a pena|qual (e )?(o |a )?melhor|pesquisa|pesquise)\\b");

  /** Erro do Gemini com o código HTTP, para decidir se dá para tentar outro modelo. */
  static class Falha extends Exception {
    final int codigo;

    Falha(int codigo, String msg) {
      super(msg);
      this.codigo = codigo;
    }
  }
  private static final int MAX_ETAPAS = 12; // controlar um app passo a passo precisa de mais etapas

  // ---------- mente própria (Mente.java): o ULTRON pensando sozinho ----------
  /** Regras extras quando é a mente própria pensando (null = conversa normal com o chefe). */
  private static final ThreadLocal<String> MENTE = new ThreadLocal<>();
  // apps onde a mente própria nunca mexe sozinha: banco, pagamento, compras e conversas
  private static final java.util.regex.Pattern APP_PROIBIDO = java.util.regex.Pattern.compile(
      "\\b(banco|bank|nubank|itau|bradesco|caixa|santander|inter|picpay|mercado pago|mercadopago|pagbank|pagseguro|c6|"
      + "neon|sicoob|sicredi|next|original|pan|bb|carteira|wallet|pay|pix|cripto|binance|corretora|rico|xp|clear|"
      + "whatsapp|telegram|instagram|messenger|facebook|mensagens|messages|sms|gmail|e-mail|email|outlook|tiktok|"
      + "twitter|x|linkedin|shopee|amazon|shein|ifood|uber|99|play store|loja|senha|password|autenticador)\\b");
  private static final java.util.regex.Pattern CMD_PROIBIDO = java.util.regex.Pattern.compile(
      "^(?:(?:ultron|jarvis)[,\\s]+)?(?:responde|responda|manda|mande|envia|envie|liga para|ligue para|chama|telefona|"
      + "apaga|apague|esquece|esqueca|deleta|exclui|aprende|aprenda|evolui|desfaz|atualiza|instala|compra|paga|transfere)\\b");

  /** A mente própria pensa com as mesmas ferramentas, mais as dela, e com as travas no código. */
  static String perguntarMente(Context c, String chave, JSONArray mensagens, Cerebro.Executor exec, String regras)
      throws Exception {
    MENTE.set(regras);
    try {
      return perguntar(c, chave, mensagens, exec);
    } finally {
      MENTE.remove();
    }
  }

  /** Trava da mente própria: devolve o motivo do bloqueio, ou null se pode. */
  private static String travaMente(String nome, JSONObject a) {
    switch (nome) {
      case "executar_comandos": {
        JSONArray cmds = a.optJSONArray("comandos");
        for (int j = 0; cmds != null && j < cmds.length(); j++) {
          if (CMD_PROIBIDO.matcher(Abridor.normalizar(cmds.optString(j))).find())
            return "BLOQUEADO: sozinho você não manda mensagens, não liga, não apaga, não compra nem se reprograma. "
                + "Para responder alguém use sugerir_resposta.";
        }
        return null;
      }
      case "escrever_email":
      case "compartilhar_texto":
        return "BLOQUEADO: sozinho você não envia nada. Use sugerir_resposta.";
      case "notificacoes": {
        String acao = Abridor.normalizar(a.optString("acao", ""));
        return acao.startsWith("respond") || acao.startsWith("botao")
            ? "BLOQUEADO: sozinho você só lê, abre e limpa notificações. Para responder use sugerir_resposta." : null;
      }
      case "agir_na_tela": {
        String tela = Controle.verTela(false);
        String app = "";
        if (tela != null && tela.startsWith("App na tela:")) {
          int fim = tela.indexOf('\n');
          app = Abridor.normalizar(tela.substring(12, fim < 0 ? tela.length() : fim));
        }
        if (APP_PROIBIDO.matcher(app).find())
          return "BLOQUEADO: sozinho você não mexe em " + app.trim() + " (banco, pagamento, compras ou conversas). "
              + "Se for importante, use falar_com_chefe no fim.";
        JSONArray acoes = a.optJSONArray("acoes");
        for (int j = 0; acoes != null && j < acoes.length(); j++) {
          String x = Abridor.normalizar(acoes.optString(j));
          if (x.matches(".*\\b(senha|codigo|pix|pagar|comprar|enviar|excluir|apagar|deletar|publicar|confirmar|transferir)\\b.*"))
            return "BLOQUEADO: essa ação ('" + acoes.optString(j) + "') precisa do chefe.";
        }
        return null;
      }
      default:
        return null;
    }
  }

  private static final java.util.regex.Pattern SAUDACAO = java.util.regex.Pattern.compile(
      "^(oi|oie|ola|bom dia|boa tarde|boa noite|e ai|eai)( tudo bem| tudo certo| tudo bom)?[ ,.!?]*$");

  static String perguntar(Context c, String chave, JSONArray mensagens, Cerebro.Executor exec) throws Exception {
    String ultimaFala = "";
    for (int i = mensagens.length() - 1; i >= 0 && ultimaFala.isEmpty(); i--) {
      JSONObject m = mensagens.optJSONObject(i);
      if (m != null && !"assistant".equals(m.optString("role"))) ultimaFala = m.optString("content");
    }
    if (SAUDACAO.matcher(Abridor.normalizar(ultimaFala).trim()).matches()) return "Oi, chefe. Em que posso ajudar?";
    JSONArray contents = new JSONArray();
    for (int i = 0; i < mensagens.length(); i++) {
      JSONObject m = mensagens.getJSONObject(i);
      String papel = "assistant".equals(m.optString("role")) ? "model" : "user";
      contents.put(new JSONObject().put("role", papel)
          .put("parts", new JSONArray().put(new JSONObject().put("text", m.optString("content")))));
    }
    List<String> feitos = new ArrayList<>();
    String modelo = escolher(c, mensagens);
    Controle.tirarImagem(); // descarta print velho de outra conversa
    boolean imagensOk = true;
    for (int etapa = 0; etapa <= MAX_ETAPAS; etapa++) {
      JSONObject conteudo;
      try {
        conteudo = chamar(c, chave, contents, exec != null, etapa == MAX_ETAPAS, modelo);
      } catch (java.net.SocketTimeoutException lento) {
        if (modelo.equals(RAPIDO)) throw lento;
        modelo = RAPIDO;
        conteudo = chamar(c, chave, contents, exec != null, etapa == MAX_ETAPAS, modelo);
      } catch (Falha f) {
        if (f.codigo == 400 && semImagens(contents)) {
          // o modelo não aceitou o print: segue só com o texto da tela
          imagensOk = false;
          conteudo = chamar(c, chave, contents, exec != null, etapa == MAX_ETAPAS, modelo);
        } else {
          // o modelo forte tem limite menor: se ele recusar logo no começo, o rápido assume
          if (etapa > 0 || modelo.equals(RAPIDO) || f.codigo == 401 || f.codigo == 403) throw new Exception(f.getMessage());
          modelo = RAPIDO;
          conteudo = chamar(c, chave, contents, exec != null, false, modelo);
        }
      }
      if (conteudo == null) break;
      JSONArray partes = conteudo.optJSONArray("parts");
      JSONArray respostas = new JSONArray();
      for (int i = 0; exec != null && partes != null && i < partes.length(); i++) {
        JSONObject chamada = partes.getJSONObject(i).optJSONObject("functionCall");
        if (chamada == null) continue;
        String nome = chamada.optString("name");
        JSONObject args = chamada.optJSONObject("args");
        String resultado = ferramenta(c, chave, nome, args == null ? new JSONObject() : args, exec, feitos);
        respostas.put(new JSONObject().put("functionResponse", new JSONObject().put("name", nome)
            .put("response", new JSONObject().put("resultado", resultado))));
      }
      if (respostas.length() == 0) {
        String t = texto(partes);
        return t.isEmpty() ? String.join(" ", feitos) : t;
      }
      String print = Controle.tirarImagem();
      if (print != null && imagensOk) {
        semImagens(contents); // só o print mais novo vai junto: mais rápido e gasta menos
        respostas.put(new JSONObject().put("inline_data",
            new JSONObject().put("mime_type", "image/jpeg").put("data", print)));
      }
      contents.put(conteudo); // devolve com as "assinaturas de pensamento", como o Gemini exige
      contents.put(new JSONObject().put("role", "user").put("parts", respostas));
    }
    return String.join(" ", feitos);
  }

  /** Tira os prints da conversa. Devolve true se havia algum. */
  private static boolean semImagens(JSONArray contents) throws Exception {
    boolean tinha = false;
    for (int i = 0; i < contents.length(); i++) {
      JSONArray partes = contents.getJSONObject(i).optJSONArray("parts");
      if (partes == null) continue;
      for (int j = partes.length() - 1; j >= 0; j--) {
        if (partes.getJSONObject(j).has("inline_data")) {
          partes.remove(j);
          tinha = true;
        }
      }
    }
    return tinha;
  }

  /** Pedido longo ou que exige raciocínio vai para o modelo forte; o resto, para o rápido. */
  private static String escolher(Context c, JSONArray mensagens) {
    if (MENTE.get() != null) return RAPIDO; // pensar sozinho o dia todo precisa ser leve
    if (Cerebro.turbo(c)) return FORTE;
    String ultima = "";
    for (int i = mensagens.length() - 1; i >= 0 && ultima.isEmpty(); i--) {
      JSONObject m = mensagens.optJSONObject(i);
      if (m != null && !"assistant".equals(m.optString("role"))) ultima = m.optString("content");
    }
    String t = Abridor.normalizar(ultima);
    return t.length() > 140 || DIFICIL.matcher(t).find() ? FORTE : RAPIDO;
  }

  // ---------- as ferramentas ----------
  private static String ferramenta(Context c, String chave, String nome, JSONObject a, Cerebro.Executor exec, List<String> feitos) {
    try {
      if (MENTE.get() != null) {
        String bloqueio = travaMente(nome, a);
        if (bloqueio != null) return bloqueio;
        switch (nome) {
          case "sugerir_resposta":
            return Mente.sugerirResposta(c, a.optString("para", ""), a.optString("texto", ""), a.optString("motivo", ""));
          case "lembrar":
            return Mente.lembrar(c, a.optString("fato", ""));
          default:
            break;
        }
      }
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
        case "pesquisar_internet":
          return pesquisar(chave, a.optString("pergunta", ""));
        case "criar_planilha":
          return Criador.planilha(c, chave, a.optString("pedido", ""), false);
        case "editar_planilha":
          return Criador.planilha(c, chave, a.optString("pedido", ""), true);
        case "criar_site":
          return Criador.site(c, chave, a.optString("pedido", ""), false);
        case "editar_site":
          return Criador.site(c, chave, a.optString("pedido", ""), true);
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
        // ---------- controle de apps (Controle.java) ----------
        case "ver_tela": {
          // sem print é bem mais rápido; o print vem quando pedido ou quando a tela não tem texto
          boolean comPrint = a.optBoolean("print", false);
          String tela = Controle.verTela(comPrint);
          if (!comPrint && tela != null && tela.contains("nenhum texto legível")) tela = Controle.verTela(true);
          return ouPermissao(c, tela);
        }
        case "agir_na_tela":
          return ouPermissao(c, Controle.agir(a.optJSONArray("acoes")));
        case "ajustar_celular":
          return Ajustes.ajustar(c, a.optString("configuracao", ""), a.optString("valor", ""));
        case "notificacoes":
          return Notificacoes.executar(c, a.optString("acao", "ler"), a.optInt("numero", -1), a.optString("texto", ""));
        case "audios":
          return Audios.executar(c, chave, a.optString("acao", "tocar"), a.optString("de", ""), a.optString("origem", ""),
              a.optString("busca", ""), a.optInt("numero", -1), a.optDouble("velocidade", 0));
        default:
          return "ferramenta desconhecida";
      }
    } catch (Exception e) {
      return "erro ao executar: " + e.getMessage();
    }
  }

  /** Se o controle de apps estiver desligado, abre a Acessibilidade e avisa o cérebro. */
  private static String ouPermissao(Context c, String resultado) {
    return resultado == null ? Controle.pedirPermissao(c) : resultado;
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
    f.put(funcao("pesquisar_internet", "Pesquisa no Google informações atuais ou que você não sabe com certeza: notícias, "
        + "preços, cotações, resultados de jogos, eventos, horários, lançamentos, fatos recentes.",
        new JSONObject().put("pergunta", campo("STRING", "o que pesquisar, como uma pergunta completa")), "pergunta"));
    JSONObject pedido = new JSONObject().put("pedido", campo("STRING",
        "o pedido completo do chefe, com TODOS os detalhes que ele deu (tema, colunas, dados, cores, textos, contatos)"));
    f.put(funcao("criar_planilha", "Cria uma planilha do Excel de qualquer tipo (controle, cronograma, orçamento, estoque, "
        + "lista, notas...), salva nos Downloads e abre.", pedido, "pedido"));
    f.put(funcao("editar_planilha", "Altera a última planilha criada (acrescentar colunas, linhas, fórmulas, mudar dados).",
        pedido, "pedido"));
    f.put(funcao("criar_site", "Cria um site/página completo (apresentação, cardápio, portfólio, convite, currículo...), "
        + "salva nos Downloads e abre no navegador.", pedido, "pedido"));
    f.put(funcao("editar_site", "Altera o último site criado (cores, textos, seções, fotos).", pedido, "pedido"));
    f.put(funcao("consultar_financas", "Soma gastos e entradas registrados das notificações dos bancos.",
        new JSONObject().put("periodo", campo("STRING", "hoje, ontem, semana, mes, 30dias ou tudo"))
            .put("tipo", campo("STRING", "gastos, entradas ou tudo")), "periodo"));
    f.put(funcao("escrever_email", "Abre um rascunho de e-mail já escrito para o chefe revisar e enviar.",
        new JSONObject().put("para", campo("STRING", "e-mail do destinatário, se o chefe disser; senão vazio"))
            .put("assunto", campo("STRING", "assunto")).put("texto", campo("STRING", "corpo completo do e-mail")),
        "assunto", "texto"));
    f.put(funcao("compartilhar_texto", "Abre a tela de compartilhar com um texto pronto (mensagem, recado, convite) "
        + "para o chefe escolher o app e o contato.", new JSONObject().put("texto", campo("STRING", "o texto pronto")), "texto"));

    // controle total do celular: ver a tela, agir em qualquer app, configurações e notificações
    f.put(funcao("ver_tela", "Lê a tela atual: o app aberto e os itens numerados ([3] botão \"Enviar\"). Com print=true "
        + "vem também um PRINT da tela (mais lento) para enxergar ícones, fotos e botões sem texto: peça só quando os textos "
        + "não bastarem. Não chame ver_tela logo depois de agir_na_tela: ela já devolve a tela final. Para mandar mensagem "
        + "de WhatsApp ou SMS, antes tente executar_comandos com 'manda pra <contato> dizendo <texto>' (instantâneo). Use para fazer algo dentro de um app que não tenha comando "
        + "pronto: abra o app com executar_comandos ('abre o <app>'), veja a tela e depois use agir_na_tela. "
        + "REGRAS: antes de enviar mensagem, publicar, comprar, pagar, transferir, apagar ou confirmar algo que não dá para "
        + "desfazer, pare e pergunte ao chefe, dizendo exatamente o que vai fazer (exceto se ele já pediu isso com todas as "
        + "letras, como 'manda oi pra Maria no WhatsApp'). Nunca digite senhas nem códigos de verificação. "
        + "Se a tela não tiver o que precisa, role ou volte em vez de chutar.",
        new JSONObject().put("motivo", campo("STRING", "o que você procura na tela (opcional)"))
            .put("print", new JSONObject().put("type", "BOOLEAN")
                .put("description", "true para mandar também o print da tela (só se precisar ver ícones ou imagens)"))));
    f.put(funcao("agir_na_tela", "Faz VÁRIAS ações seguidas na tela numa chamada só (mais rápido) e devolve a tela final. "
        + "Ações (uma por item): 'tocar Enviar' (pelo nome do botão; prefira o nome) | 'tocar 12' (pelo número da última "
        + "leitura; números só valem até a tela mudar) | 'segurar <nome ou número>' | 'digitar 5: texto' (no campo 5) | "
        + "'digitar: texto' (no campo selecionado) | 'enter' (botão de enviar/pesquisar do teclado) | 'ponto X Y' (toca "
        + "na posição do print, X e Y de 0 a 1000) | 'rolar baixo' / 'rolar cima' / 'rolar esquerda' / 'rolar direita' | "
        + "'voltar' | 'inicio' | 'recentes' | 'esperar 2' (segundos). Ex.: ['tocar Pesquisar', 'digitar: pizza', 'enter']. "
        + "SEJA RÁPIDO: junte numa chamada só todas as ações que você já consegue prever (até 10), em vez de uma por vez. "
        + "Se uma ação falhar, as seguintes não são feitas. Mesmas REGRAS de ver_tela.",
        new JSONObject().put("acoes", new JSONObject().put("type", "ARRAY")
            .put("items", new JSONObject().put("type", "STRING")).put("description", "as ações, em ordem (até 10)")),
        "acoes"));
    f.put(funcao("ajustar_celular", "Muda configurações do celular: wifi, bluetooth, dados, aviao, localizacao, "
        + "ponto de acesso, economia de bateria, nfc, modo escuro, lanterna, brilho, nao perturbe, rotacao, tempo de tela.",
        new JSONObject().put("configuracao", campo("STRING", "qual configuração"))
            .put("valor", campo("STRING", "ligar, desligar ou alternar; no brilho: número de 0 a 100, aumentar, diminuir, "
                + "maximo, minimo ou automatico; no tempo de tela: ex. '30 segundos', '2 minutos'")),
        "configuracao", "valor"));
    f.put(funcao("notificacoes", "Mexe nas notificações da barra. Use 'ler' primeiro para ver a lista numerada. "
        + "Ações: ler | abrir (abre o app na notificação) | responder (resposta rápida, ex. WhatsApp) | botao (aperta um "
        + "botão da notificação, ex. 'Marcar como lida') | limpar (uma) | limpar_todas. Mesmas REGRAS de ver_tela.",
        new JSONObject().put("acao", campo("STRING", "ler, abrir, responder, botao, limpar ou limpar_todas"))
            .put("numero", campo("INTEGER", "número da notificação na última lista; -1 se não precisar"))
            .put("texto", campo("STRING", "texto da resposta ou nome do botão; vazio se não precisar")),
        "acao"));
    f.put(funcao("audios", "Áudios do celular: do WhatsApp (mensagens de voz), Telegram, gravações, músicas e downloads. "
        + "Ações: tocar (toca no alto-falante) | ouvir (transcreve e resume o que foi dito: use quando o chefe perguntar "
        + "'o que a Maria disse no áudio') | listar (os 12 mais recentes, numerados) | pausar | continuar | parar | "
        + "velocidade. Depois de ouvir, conte ao chefe com suas palavras, curto. Se não achar, abra a conversa no WhatsApp "
        + "e toque em reproduzir com agir_na_tela.",
        new JSONObject().put("acao", campo("STRING", "tocar, ouvir, listar, pausar, continuar, parar ou velocidade"))
            .put("de", campo("STRING", "nome de quem mandou o áudio, ou 'ultimo' para o mais recente; vazio se não importar"))
            .put("origem", campo("STRING", "whatsapp, telegram, gravacoes, musica, downloads ou qualquer"))
            .put("busca", campo("STRING", "parte do nome do arquivo, se o chefe disser; senão vazio"))
            .put("numero", campo("INTEGER", "número do áudio na última lista; -1 se não usar"))
            .put("velocidade", campo("NUMBER", "1, 1.5, 2...; 0 para manter")),
        "acao"));
    if (MENTE.get() != null) {
      f.put(funcao("sugerir_resposta", "Prepara uma resposta para alguém e mostra ao chefe numa notificação: ele aprova com "
          + "um toque e só então ela é enviada. É o ÚNICO jeito de responder alguém sozinho.",
          new JSONObject().put("para", campo("STRING", "nome da pessoa ou grupo, como aparece na notificação"))
              .put("texto", campo("STRING", "a resposta pronta, no jeito do chefe falar"))
              .put("motivo", campo("STRING", "em poucas palavras, por que vale responder")), "para", "texto"));
      f.put(funcao("lembrar", "Guarda na sua memória um fato duradouro que o CHEFE contou numa conversa com você.",
          new JSONObject().put("fato", campo("STRING", "o fato em 1ª pessoa do chefe, curto: 'eu trabalho no centro'")),
          "fato"));
    }
    return new JSONArray().put(new JSONObject().put("functionDeclarations", f));
  }

  // ---------- conversa com o Gemini ----------
  private static JSONObject chamar(Context c, String chave, JSONArray contents, boolean comFerramentas,
      boolean soResponder, String modelo) throws Exception {
    JSONObject corpo = new JSONObject();
    corpo.put("system_instruction", new JSONObject().put("parts",
        new JSONArray().put(new JSONObject().put("text", Cerebro.sistema(c, comFerramentas)
            + (MENTE.get() == null ? "" : "\n\n" + MENTE.get())))));
    corpo.put("contents", contents);
    corpo.put("generationConfig", new JSONObject().put("maxOutputTokens", modelo.equals(FORTE) ? 8192 : 2048));
    if (comFerramentas) {
      corpo.put("tools", ferramentas());
      if (soResponder) corpo.put("toolConfig", new JSONObject().put("functionCallingConfig",
          new JSONObject().put("mode", "NONE")));
    }
    // conversa: se o Google travar, espera pouco e o modelo rápido assume (antes esperava 10 minutos)
    JSONArray candidatos = enviar(modelo, chave, corpo, modelo.equals(FORTE) ? 45000 : 20000).optJSONArray("candidates");
    if (candidatos == null || candidatos.length() == 0) return null;
    return candidatos.getJSONObject(0).optJSONObject("content");
  }

  /** Gera conteúdo grande (planilha em JSON ou site em HTML) com o modelo forte; se ele recusar, o rápido assume. */
  static String gerar(String chave, String sistema, String pedido, boolean json, int maxTokens) throws Exception {
    JSONObject config = new JSONObject().put("maxOutputTokens", maxTokens);
    if (json) config.put("responseMimeType", "application/json");
    JSONObject corpo = new JSONObject()
        .put("system_instruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", sistema))))
        .put("contents", new JSONArray().put(new JSONObject().put("role", "user")
            .put("parts", new JSONArray().put(new JSONObject().put("text", pedido)))))
        .put("generationConfig", config);
    JSONObject r;
    try {
      r = enviar(FORTE, chave, corpo);
    } catch (Falha f) {
      if (f.codigo == 401 || f.codigo == 403) throw f;
      r = enviar(RAPIDO, chave, corpo);
    }
    JSONArray cands = r.optJSONArray("candidates");
    JSONObject cont = cands == null || cands.length() == 0 ? null : cands.getJSONObject(0).optJSONObject("content");
    String t = texto(cont == null ? null : cont.optJSONArray("parts"));
    if (t.isEmpty()) throw new Exception("resposta vazia");
    return t;
  }

  /** Ouve um áudio (transcrição pelo Gemini). O rápido tenta primeiro; se recusar, o 2.5 assume. */
  static String ouvir(String chave, byte[] audio, String mime, String pedido) throws Exception {
    JSONObject corpo = new JSONObject()
        .put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", new JSONArray()
            .put(new JSONObject().put("text", pedido))
            .put(new JSONObject().put("inline_data", new JSONObject().put("mime_type", mime)
                .put("data", Base64.encodeToString(audio, Base64.NO_WRAP)))))))
        .put("generationConfig", new JSONObject().put("maxOutputTokens", 4096));
    JSONObject r;
    try {
      r = enviar(RAPIDO, chave, corpo);
    } catch (Falha f) {
      if (f.codigo == 401 || f.codigo == 403) throw f;
      r = enviar(BUSCA, chave, corpo);
    }
    JSONArray cands = r.optJSONArray("candidates");
    JSONObject cont = cands == null || cands.length() == 0 ? null : cands.getJSONObject(0).optJSONObject("content");
    String t = texto(cont == null ? null : cont.optJSONArray("parts"));
    return t.isEmpty() ? "Não consegui entender o áudio." : t;
  }

  /** Para a auto-evolução: o modelo forte escreve código em JSON; se recusar, o 2.5 assume. */
  static String programar(String chave, String sistema, String pedido) throws Exception {
    JSONObject corpo = new JSONObject()
        .put("system_instruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", sistema))))
        .put("contents", new JSONArray().put(new JSONObject().put("role", "user")
            .put("parts", new JSONArray().put(new JSONObject().put("text", pedido)))))
        .put("generationConfig", new JSONObject().put("maxOutputTokens", 65536).put("responseMimeType", "application/json"));
    JSONObject r;
    try {
      r = enviar(FORTE, chave, corpo);
    } catch (Falha f) {
      if (f.codigo == 401 || f.codigo == 403) throw f;
      r = enviar(BUSCA, chave, corpo);
    }
    JSONArray cands = r.optJSONArray("candidates");
    JSONObject cont = cands == null || cands.length() == 0 ? null : cands.getJSONObject(0).optJSONObject("content");
    String t = texto(cont == null ? null : cont.optJSONArray("parts"));
    if (t.isEmpty()) throw new Exception("o Gemini não devolveu código");
    return t;
  }

  /** O pesquisador: uma consulta separada, com a Pesquisa Google ligada. Devolve a resposta e as fontes. */
  static String pesquisar(String chave, String pergunta) {
    if (pergunta.trim().isEmpty()) return "nada para pesquisar";
    try {
      String hoje = new java.text.SimpleDateFormat("d 'de' MMMM 'de' yyyy", new Locale("pt", "BR"))
          .format(new java.util.Date());
      JSONObject corpo = new JSONObject()
          .put("system_instruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text",
              "Pesquise no Google e responda em português do Brasil, curto e direto, com números, datas e nomes exatos. "
                  + "Se as fontes discordarem, diga. Hoje é " + hoje + "."))))
          .put("contents", new JSONArray().put(new JSONObject().put("role", "user")
              .put("parts", new JSONArray().put(new JSONObject().put("text", pergunta)))))
          .put("tools", new JSONArray().put(new JSONObject().put("google_search", new JSONObject())))
          .put("generationConfig", new JSONObject().put("maxOutputTokens", 1500));
      JSONArray cands = enviar(BUSCA, chave, corpo).optJSONArray("candidates");
      if (cands == null || cands.length() == 0) return "a pesquisa não trouxe resultado";
      JSONObject cand = cands.getJSONObject(0);
      JSONObject cont = cand.optJSONObject("content");
      String resposta = texto(cont == null ? null : cont.optJSONArray("parts"));
      List<String> fontes = new ArrayList<>();
      JSONObject meta = cand.optJSONObject("groundingMetadata");
      JSONArray pedacos = meta == null ? null : meta.optJSONArray("groundingChunks");
      for (int i = 0; pedacos != null && i < pedacos.length() && fontes.size() < 3; i++) {
        JSONObject web = pedacos.getJSONObject(i).optJSONObject("web");
        String titulo = web == null ? "" : web.optString("title");
        if (!titulo.isEmpty() && !fontes.contains(titulo)) fontes.add(titulo);
      }
      if (resposta.isEmpty()) return "a pesquisa não trouxe resultado";
      return resposta + (fontes.isEmpty() ? "" : "\n(Fontes: " + String.join(", ", fontes) + ")");
    } catch (Falha f) {
      return f.codigo == 429 ? "limite grátis de pesquisas atingido por agora" : "a pesquisa falhou: " + f.getMessage();
    } catch (Exception e) {
      return "a pesquisa falhou: sem conexão";
    }
  }

  private static JSONObject enviar(String modelo, String chave, JSONObject corpo) throws Exception {
    return enviar(modelo, chave, corpo, 600000); // sites grandes e a auto-evolução demoram
  }

  private static JSONObject enviar(String modelo, String chave, JSONObject corpo, int esperaMax) throws Exception {
    HttpURLConnection h = (HttpURLConnection) new URL(
        "https://generativelanguage.googleapis.com/v1beta/models/" + modelo + ":generateContent").openConnection();
    h.setRequestMethod("POST");
    h.setDoOutput(true);
    h.setConnectTimeout(15000);
    h.setReadTimeout(esperaMax);
    h.setRequestProperty("x-goog-api-key", chave);
    h.setRequestProperty("content-type", "application/json");
    try (OutputStream os = h.getOutputStream()) {
      os.write(corpo.toString().getBytes(StandardCharsets.UTF_8));
    }
    int codigo = h.getResponseCode();
    String txt = ler(codigo < 300 ? h.getInputStream() : h.getErrorStream());
    h.disconnect();
    if (codigo >= 300) throw new Falha(codigo, explicar(codigo, txt));
    return new JSONObject(txt);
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
