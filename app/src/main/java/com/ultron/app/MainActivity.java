package com.ultron.app;

import android.app.Activity;
import android.Manifest;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.pm.ResolveInfo;
import android.speech.RecognitionListener;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.Settings;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity implements TextToSpeech.OnInitListener {


  private static final int REQ_VOZ = 7;
  private static final int REQ_RESPOSTA = 8;
  private static final int REQ_FOTO = 9;       // olhos: a câmera tirou a foto
  private static final int REQ_CAMERA = 10;    // permissão da câmera
  private static final String PRONTO = "Toque no holograma ou diga Ultron";

  // despertador que conversa
  private boolean despertando = false;
  private int tentativasDespertar = 0, volumeAlarmeAntes = -1;
  private android.media.Ringtone toqueAlarme;
  private String idiomaOuvir = "pt-BR"; // o tradutor troca o idioma de ouvir a cada vez
  static volatile boolean aberta = false; // a mente própria não atrapalha quando o chefe está aqui
  private final Handler ui = new Handler(Looper.getMainLooper());
  private SharedPreferences prefs;
  private TextToSpeech tts;
  private boolean ttsPronto = false;
  private JSONArray historico = new JSONArray();
  private Tela tela;
  private boolean ocupado = false;
  private boolean avisouVoz = false;
  private boolean ouvirDepois = false;
  private String respondendoPara = null;
  // ouvir sem janela (funciona com a tela bloqueada e mantém o HUD na frente)
  private SpeechRecognizer reconhecedor;
  private boolean escutando = false;
  private boolean ouvidoPronto = false;
  private boolean semJanelaFalhou = false;
  private int falhasSemJanela = 0; // microfone ocupado (ex.: outro app ouvindo) costuma passar em menos de 1 s
  // olhos (câmera)
  private Uri fotoUri;
  private String fotoPergunta;

  @Override
  protected void onCreate(Bundle estado) {
    super.onCreate(estado);
    prefs = getSharedPreferences("jarvis", MODE_PRIVATE);
    tts = new TextToSpeech(this, this);
    getWindow().setStatusBarColor(Tela.FUNDO);
    getWindow().setNavigationBarColor(Tela.FUNDO);
    tela = new Tela(this);
    setContentView(tela.raiz);
    setStatus(PRONTO);
    VozPropria.aquecer(this); // carrega a voz própria em segundo plano
    saudar();
    chamadoDeVoz(getIntent());
    if (AvisoService.RESPONDER.equals(getIntent().getAction())) {
      ui.postDelayed(() -> perguntarResposta(getIntent()), 600);
    } else if (chave().isEmpty()) {
      pedirChave();
    } else if (Despertar.ACAO.equals(getIntent().getAction())) {
      getIntent().setAction(null);
      ui.postDelayed(this::despertar, 1200);
    } else if (Pergunta.ACAO.equals(getIntent().getAction())) {
      getIntent().setAction(null);
      ui.postDelayed(this::perguntaDoDia, 1000);
    } else if (Proativo.ACAO.equals(getIntent().getAction())) {
      final Intent it = getIntent();
      ui.postDelayed(() -> resumoProativo(it), 900);
    } else if (chamadoDeVoz(getIntent())) {
      ui.postDelayed(this::ouvir, 500);
    } else if (getIntent().hasExtra("pedido")) {
      pedidoDoPainel(getIntent());
    } else {
      inicializar();
    }
  }

  @Override
  protected void onNewIntent(Intent intent) {
    super.onNewIntent(intent);
    if (chamadoDeVoz(intent)) ouvir();
    else if (Proativo.ACAO.equals(intent.getAction())) resumoProativo(intent);
    else if (Despertar.ACAO.equals(intent.getAction())) {
      intent.setAction(null);
      despertar();
    }
    else if (Pergunta.ACAO.equals(intent.getAction())) {
      intent.setAction(null);
      perguntaDoDia();
    }
    else if (AvisoService.RESPONDER.equals(intent.getAction())) perguntarResposta(intent);
    else if (intent.hasExtra("pedido")) pedidoDoPainel(intent);
  }

  @Override
  protected void onResume() {
    super.onResume();
    EraDeUltron.aplicar(this);
    Notificacoes.religar(this); // leitor de notificações caído = respostas automáticas mudas
    final String checkup = Checkup.automatico(this); // 1x por dia: só fala se algo importante quebrou
    if (checkup != null) ui.postDelayed(() -> {
      if (!escutando && !ocupado) responder(checkup);
    }, 7000);
    if (tela != null) tela.atualizarClima(false);
    Escuta.garantir(this);
    Proativo.agendar(this);
    Mente.agendar(this);
    aberta = true;
    // autoconserto: se eu travei da última vez, conto e já começo a me consertar
    ui.postDelayed(() -> {
      if (ocupado || isFinishing()) return;
      String conserto = Autoconserto.verificar(this);
      if (conserto != null) responder(conserto);
    }, 2500);
    // procura versão nova sozinho (no máximo a cada 6 horas), só mostrando, sem falar
    ui.postDelayed(() -> Atualizador.verificar(this, false, t -> balao(t, false, false)), 5000);
  }

  @Override
  protected void onPause() {
    aberta = false;
    super.onPause();
  }

  @Override
  protected void onDestroy() {
    if (reconhecedor != null) {
      reconhecedor.destroy();
      reconhecedor = null;
    }
    if (tts != null) {
      tts.stop();
      tts.shutdown();
    }
    super.onDestroy();
  }

  // ---------- TELA (o visual fica em Tela.java) ----------
  private int dp(int v) {
    return tela.dp(v);
  }

  private void balao(String texto, boolean doUsuario, boolean erro) {
    tela.balao(texto, doUsuario, erro);
    Grafico.Dados g = Grafico.pendente; // status do traje ou simulação: painel embaixo da fala
    if (!doUsuario && g != null) {
      Grafico.pendente = null;
      tela.mostrarExtra(new Grafico(this, g));
    }
  }

  private void setStatus(String t) {
    tela.status(t);
  }

  // Sequência de inicialização ao abrir pelo ícone
  private void inicializar() {
    String[] etapas = {"Iniciando sistemas…", "Carregando memória…", "Conectando redes neurais…", "Calibrando ironia…",
        "ULTRON online"};
    tela.reator.estado(Reator.PENSANDO);
    for (int i = 0; i < etapas.length; i++) {
      final String e = etapas[i];
      ui.postDelayed(() -> setStatus(e), i * 450L);
    }
    ui.postDelayed(() -> {
      tela.reator.estado(Reator.PARADO);
      setStatus(PRONTO);
      ouvir();
    }, etapas.length * 450L + 300);
  }

  private void saudar() {
    balao("ULTRON online. Diga o que precisa, chefe.", false, false);
  }

  void novaConversa() {
    pararFala();
    tela.reator.estado(Reator.PARADO);
    historico = new JSONArray();
    tela.limpar();
    saudar();
    setStatus(PRONTO);
  }

  // ---------- CHAVE DA API ----------
  private String chave() {
    return prefs.getString("chave", "");
  }

  void pedirChave() {
    EditText entrada = new EditText(this);
    entrada.setHint("AIza...");
    entrada.setSingleLine(true);
    entrada.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
    entrada.setText(chave());
    FrameLayout caixa = new FrameLayout(this);
    caixa.setPadding(dp(20), dp(8), dp(20), 0);
    caixa.addView(entrada);
    new AlertDialog.Builder(this)
      .setTitle("Chave da API do Gemini")
      .setMessage("Crie a chave grátis em aistudio.google.com/apikey e cole aqui. Ela fica guardada só neste celular.")
      .setView(caixa)
      .setPositiveButton("Salvar", (d, w) -> {
        prefs.edit().putString("chave", entrada.getText().toString().trim()).apply();
        setStatus("Chave salva. " + PRONTO);
      })
      .setNeutralButton("Voz", (d, w) -> Voz.configurar(this))
      .setNegativeButton("Cancelar", null)
      .show();
  }

  // ---------- OUVIR ----------
  void ouvir() {
    if (despertando && toqueAlarme != null) { // tocou no holograma com o alarme tocando: acordou
      acordou();
      return;
    }
    if (escutando && reconhecedor != null) {
      // tocou de novo no holograma: para de ouvir
      escutando = false;
      reconhecedor.cancel();
      Escuta.retomar(this);
      tela.reator.estado(Reator.PARADO);
      setStatus(PRONTO);
      return;
    }
    if (ocupado) return;
    if (chave().isEmpty()) {
      pedirChave();
      return;
    }
    pararFala();
    if (ouvirSemJanela()) return;
    ouvirComJanela();
  }

  // O jeito antigo: a janelinha do Google
  private void ouvirComJanela() {
    Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, idiomaOuvir);
    i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Pode falar, senhor");
    try {
      Escuta.pausar(this);
      startActivityForResult(i, REQ_VOZ);
      setStatus("Ouvindo…");
      tela.reator.estado(Reator.OUVINDO);
    } catch (Exception e) {
      setStatus("Reconhecimento de voz indisponível. Instale ou atualize o app Google.");
    }
  }

  // Botão do celular, botão do fone Bluetooth ou "comando de voz"
  // Um toque no painel da tela inicial (gastos, notícias…) já chega como pedido pronto
  private void pedidoDoPainel(Intent it) {
    final String pedido = it.getStringExtra("pedido");
    it.removeExtra("pedido");
    if (pedido != null && !pedido.trim().isEmpty()) ui.postDelayed(() -> enviar(pedido), 500);
  }

  private boolean chamadoDeVoz(Intent it) {
    String a = it.getAction();
    boolean voz = Intent.ACTION_ASSIST.equals(a) || Intent.ACTION_VOICE_COMMAND.equals(a) || Escuta.ACORDAR.equals(a)
        || "android.speech.action.VOICE_SEARCH_HANDS_FREE".equals(a);
    if (voz && Build.VERSION.SDK_INT >= 27) {
      setShowWhenLocked(true);
      setTurnScreenOn(true);
    }
    return voz;
  }

  // ---------- RESPONDER MENSAGENS POR VOZ ----------
  private void perguntarResposta(Intent it) {
    String quem = it.getStringExtra("quem");
    if (quem == null) return;
    if (Build.VERSION.SDK_INT >= 27) {
      setShowWhenLocked(true);
      setTurnScreenOn(true);
    }
    respondendoPara = quem;
    pararFala();
    Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR");
    i.putExtra(RecognizerIntent.EXTRA_PROMPT, "O que respondo para " + quem + "?");
    try {
      Escuta.pausar(this);
      startActivityForResult(i, REQ_RESPOSTA);
      setStatus("Resposta para " + quem);
      tela.reator.estado(Reator.OUVINDO);
    } catch (Exception e) {
      setStatus("Reconhecimento de voz indisponível.");
    }
  }

  private void terminarResposta(int resultado, Intent dados) {
    setStatus(PRONTO);
    tela.reator.estado(Reator.PARADO);
    if (resultado != RESULT_OK || dados == null || respondendoPara == null) return;
    ArrayList<String> r = dados.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
    if (r == null || r.isEmpty()) return;
    String texto = r.get(0).trim();
    String fala;
    if (AvisoService.cancelou(texto)) {
      fala = "Certo, senhor, não respondi " + respondendoPara + ".";
    } else {
      balao("Para " + respondendoPara + ": " + texto, true, false);
      fala = AvisoService.responder(this, respondendoPara, texto);
    }
    respondendoPara = null;
    balao(fala, false, false);
    falar(fala);
  }

  @Override
  protected void onActivityResult(int pedido, int resultado, Intent dados) {
    super.onActivityResult(pedido, resultado, dados);
    Escuta.retomar(this);
    if (pedido == REQ_RESPOSTA) {
      terminarResposta(resultado, dados);
      return;
    }
    if (pedido == REQ_FOTO) {
      tirouFoto(resultado);
      return;
    }
    if (pedido != REQ_VOZ) return;
    setStatus(PRONTO);
    tela.reator.estado(Reator.PARADO);
    if ((resultado != RESULT_OK || dados == null) && despertando) {
      ui.postDelayed(this::insistir, 1500);
      return;
    }
    if (resultado != RESULT_OK || dados == null) return;
    ArrayList<String> r = dados.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
    if (r != null && !r.isEmpty()) enviar(r.get(0));
  }

  void enviarCampo() {
    String t = tela.campo.getText().toString();
    if (t.trim().isEmpty() || ocupado) return;
    tela.campo.setText("");
    enviar(t);
  }

  // ---------- PENSAR ----------
  void enviar(String bruto) {
    final String texto = bruto.trim();
    if (texto.isEmpty() || ocupado) return;
    if (chave().isEmpty()) {
      pedirChave();
      return;
    }
    pararFala();
    balao(texto, true, false);
    if (despertando) {
      acordou();
      return;
    }
    // tradutor ao vivo: cada fala vira a outra língua
    if (Tradutor.ativo && !Tradutor.ehComando(texto)) {
      traduzirVez(texto);
      return;
    }
    // olhos: "o que é isso?", "lê isso pra mim"
    if (Visao.pedido(texto)) {
      olhar(texto);
      return;
    }
    // 0) protocolo seu: o cérebro executa as ações descritas
    String plano = Cerebro.protocolo(this, texto);
    if (plano != null) {
      pensar(plano);
      return;
    }
    // 1) comandos exatos: rápidos e sem gastar o Gemini
    if (Localizacao.reconhece(this, texto) && Localizacao.semPermissao(this)) {
      responder("Preciso da permissão de localização, chefe. Autorize e peça de novo.");
      return;
    }
    if (!Localizacao.reconhece(this, texto) && !Informacoes.reconhece(texto)) {
      String local = comandoLocal(texto);
      if (local != null) {
        boolean tradutorAntes = Tradutor.ativo;
        responder(local);
        idiomaOuvir = Tradutor.idiomaDaVez();
        if (Tradutor.ativo && !tradutorAntes) ouvirDepois = true; // o tradutor começa ouvindo você
        return;
      }
    }
    // 2) o resto vai para o cérebro, que pode decidir executar comandos
    if (!Localizacao.reconhece(this, texto) && !Informacoes.reconhece(texto)) {
      pensar(texto);
      return;
    }
    ocupado = true;
    setStatus("Buscando…");
    tela.reator.estado(Reator.PENSANDO);
    new Thread(() -> {
      {
        String r = executarComando(texto);
        ui.post(() -> {
          ocupado = false;
          setStatus(PRONTO);
          responder(r == null ? "Não consegui, chefe." : r);
          tela.atualizarClima(true);
        });
      }
    }).start();
  }

  // Manda um pedido para o cérebro (Gemini com ferramentas)
  private void pensar(String pedido) {
    try {
      historico.put(new JSONObject().put("role", "user").put("content", pedido));
    } catch (JSONException ignorado) {
      return;
    }
    ocupado = true;
    setStatus("Pensando…");
    tela.reator.estado(Reator.PENSANDO);
    final String k = chave();
    final JSONArray mensagens = recorte();
    new Thread(() -> {
      String resposta = null;
      String erro = null;
      try {
        resposta = Cerebro.perguntar(this, k, mensagens, this::executarComando);
      } catch (UnknownHostException | SocketTimeoutException e) {
        erro = "Parece que estou sem internet, chefe.";
      } catch (Exception e) {
        erro = e.getMessage() == null ? "Tive um problema para responder." : e.getMessage();
      }
      final String r = resposta;
      final String er = erro;
      ui.post(() -> terminar(r, er));
    }).start();
  }

  private void responder(String r) {
    balao(r, false, false);
    falar(r);
  }

  // Comandos que rodam na tela (sem internet). Devolve a resposta ou null.
  private String comandoLocal(String texto) {
    if (Abridor.normalizar(texto).matches("^(comeca |inicia |abre )?(uma )?(nova conversa|conversa nova|limpa a conversa|apaga a conversa|esquece (essa|esta) conversa)[.!]*$")) {
      novaConversa();
      return "Conversa nova, chefe. O que eu falei antes já era.";
    }
    String r = Atualizador.comando(this, texto, this::responder);
    if (r != null) return r;
    r = Cerebro.comando(this, texto);
    if (r != null) return r;
    r = Escuta.comando(this, texto);
    if (r != null && r.startsWith("Modo escuta ativado") && Settings.canDrawOverlays(this) && Proativo.pedirBateria(this)) {
      r = "Escuta ligada, chefe. Agora libere a economia de bateria para mim, senão o sistema me desliga no meio do sono.";
    } else if (r != null && r.startsWith("Modo escuta ativado") && !Settings.canDrawOverlays(this)) {
      r = "Escuta ligada, chefe. Para eu abrir sozinho quando você me chamar, ative Exibir sobre outros apps para o ULTRON.";
      try {
        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
      } catch (Exception ignorado) {
        // abre pelas configurações
      }
    }
    if (r != null) return r;
    r = AvisoService.comando(this, texto);
    if (r != null) return r;
    r = Musica.tentar(this, texto);
    if (r != null) return r;
    return Abridor.tentar(this, texto);
  }

  // Executa um comando vindo do cérebro (roda fora da tela). Devolve o resultado ou null.
  private String executarComando(String cmd) {
    if (Localizacao.reconhece(this, cmd)) {
      if (checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED)
        return "sem permissão de localização: peça ao chefe para dizer 'onde eu estou' e autorizar";
      return Localizacao.responder(this, cmd);
    }
    if (Informacoes.reconhece(cmd)) return Informacoes.responder(this, cmd);
    final String[] r = new String[1];
    CountDownLatch pronto = new CountDownLatch(1);
    ui.post(() -> {
      try {
        Dialogo.interno = true; // ordem do cérebro, não fala do usuário: não vira papo da conversa a três
        r[0] = comandoLocal(cmd);
      } finally {
        Dialogo.interno = false;
        pronto.countDown();
      }
    });
    try {
      pronto.await(10, TimeUnit.SECONDS);
    } catch (InterruptedException ignorado) {
      // segue
    }
    return r[0];
  }

  private void terminar(String resposta, String erro) {
    ocupado = false;
    setStatus(PRONTO);
    if (resposta != null) {
      String fala = resposta.isEmpty() ? "Até eu fiquei sem palavras, chefe. Pergunte de outro jeito." : resposta;
      // a mente própria aprende sozinha com as conversas
      JSONObject ultimaFala = historico.optJSONObject(historico.length() - 1);
      if (ultimaFala != null && "user".equals(ultimaFala.optString("role")))
        Mente.registrarConversa(this, ultimaFala.optString("content"), fala);
      try {
        historico.put(new JSONObject().put("role", "assistant").put("content", fala));
      } catch (JSONException ignorado) {
        // segue sem guardar
      }
      balao(fala, false, false);
      ouvirDepois = Cerebro.modoConversa(this) || fala.endsWith("?");
      falar(fala);
    } else {
      if (historico.length() > 0) historico.remove(historico.length() - 1);
      tela.reator.estado(Reator.PARADO);
      balao(erro, false, true);
    }
  }

  private JSONArray recorte() {
    int inicio = Math.max(0, historico.length() - 20);
    JSONArray saida = new JSONArray();
    for (int i = inicio; i < historico.length(); i++) {
      JSONObject m = historico.optJSONObject(i);
      if (m == null) continue;
      if (saida.length() == 0 && !"user".equals(m.optString("role"))) continue;
      saida.put(m);
    }
    return saida;
  }

  // ---------- OUVIR SEM JANELA ----------
  /** Usa o reconhecimento do Google por dentro, sem abrir a janela. Devolve false para usar a janela. */
  private boolean tentarOffline = false; // a internet falhou: a próxima escuta usa o reconhecimento sem internet

  private boolean ouvirSemJanela() {
    if (semJanelaFalhou || checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
      return false;
    try {
      if (reconhecedor == null) {
        ComponentName servico = servicoDeVoz();
        if (servico == null) return false;
        reconhecedor = SpeechRecognizer.createSpeechRecognizer(this, servico);
        reconhecedor.setRecognitionListener(new Ouvinte());
      }
      final Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
      i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
      i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, idiomaOuvir);
      i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
      i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getPackageName());
      if (tentarOffline) i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
      Escuta.pausar(this);
      escutando = true;
      ouvidoPronto = false;
      setStatus("Ouvindo…");
      tela.reator.estado(Reator.OUVINDO);
      // dá um instante para o modo escuta soltar o microfone
      ui.postDelayed(() -> {
        try {
          if (reconhecedor != null && escutando) reconhecedor.startListening(i);
        } catch (Exception e) {
          falhouSemJanela();
        }
      }, 300);
      return true;
    } catch (Exception e) {
      semJanelaFalhou = true;
      return false;
    }
  }

  /** O serviço de reconhecimento do Google (o padrão do celular pode ser o próprio ULTRON, que não reconhece nada). */
  private ComponentName servicoDeVoz() {
    List<ResolveInfo> lista = getPackageManager().queryIntentServices(new Intent(RecognitionService.SERVICE_INTERFACE), 0);
    ComponentName melhor = null;
    int nota = -1;
    for (ResolveInfo r : lista) {
      if (r.serviceInfo == null || getPackageName().equals(r.serviceInfo.packageName)) continue;
      String pacote = r.serviceInfo.packageName;
      int n = pacote.equals("com.google.android.googlequicksearchbox") ? 3 : pacote.equals("com.google.android.tts") ? 2
          : pacote.startsWith("com.google") ? 1 : 0;
      if (n > nota) {
        nota = n;
        melhor = new ComponentName(pacote, r.serviceInfo.name);
      }
    }
    return melhor;
  }

  /** O jeito sem janela não funcionou neste celular: volta para a janela do Google. */
  private void falhouSemJanela() {
    semJanelaFalhou = true;
    escutando = false;
    if (reconhecedor != null) {
      try {
        reconhecedor.destroy();
      } catch (Exception ignorado) {
        // já foi
      }
      reconhecedor = null;
    }
    ouvirComJanela();
  }

  private class Ouvinte implements RecognitionListener {
    @Override
    public void onReadyForSpeech(Bundle b) {
      ouvidoPronto = true;
      falhasSemJanela = 0;
    }

    @Override
    public void onBeginningOfSpeech() {
      ouvidoPronto = true;
    }

    @Override
    public void onRmsChanged(float db) {
      // volume real da sua voz para o holograma (o Google manda de -2 a 10 dB)
      tela.reator.nivel((db + 2f) / 12f);
    }

    @Override
    public void onBufferReceived(byte[] b) {
    }

    @Override
    public void onEndOfSpeech() {
      setStatus("Processando…");
    }

    @Override
    public void onError(int erro) {
      if (!escutando) return;
      boolean nuncaOuviu = !ouvidoPronto;
      escutando = false;
      boolean semRede = erro == SpeechRecognizer.ERROR_NETWORK || erro == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
          || erro == SpeechRecognizer.ERROR_SERVER;
      if (semRede && !tentarOffline && !despertando) {
        // a internet do Google falhou: tenta de novo na hora, ouvindo sem internet
        tentarOffline = true;
        setStatus("Rede lenta. Ouvindo sem internet…");
        ui.postDelayed(MainActivity.this::ouvir, 200);
        return;
      }
      tentarOffline = false;
      if (nuncaOuviu && erro != SpeechRecognizer.ERROR_NO_MATCH && erro != SpeechRecognizer.ERROR_SPEECH_TIMEOUT
          && erro != SpeechRecognizer.ERROR_NETWORK && erro != SpeechRecognizer.ERROR_NETWORK_TIMEOUT) {
        // antes de cair na janela do Google, tenta de novo: o microfone pode estar só ocupado por um instante
        if (++falhasSemJanela < 3 && erro != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
          try {
            if (reconhecedor != null) reconhecedor.destroy();
          } catch (Exception ignorado) {
            // já destruído
          }
          reconhecedor = null;
          setStatus(erro == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || erro == SpeechRecognizer.ERROR_AUDIO
              ? "Microfone ocupado. Tentando de novo…" : "Tentando de novo…");
          ui.postDelayed(MainActivity.this::ouvir, 800);
          return;
        }
        falhasSemJanela = 0;
        falhouSemJanela();
        return;
      }
      Escuta.retomar(MainActivity.this);
      tela.reator.estado(Reator.PARADO);
      if (despertando) {
        ui.postDelayed(MainActivity.this::insistir, 1500);
        return;
      }
      setStatus(erro == SpeechRecognizer.ERROR_NETWORK || erro == SpeechRecognizer.ERROR_NETWORK_TIMEOUT
          ? "Sem internet para ouvir. Toque e tente de novo." : PRONTO);
    }

    @Override
    public void onResults(Bundle b) {
      escutando = false;
      tentarOffline = false;
      Escuta.retomar(MainActivity.this);
      tela.reator.estado(Reator.PARADO);
      setStatus(PRONTO);
      ArrayList<String> r = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
      if (r != null && !r.isEmpty() && !r.get(0).trim().isEmpty()) enviar(r.get(0));
    }

    @Override
    public void onPartialResults(Bundle b) {
      ArrayList<String> r = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
      if (r != null && !r.isEmpty() && !r.get(0).trim().isEmpty()) setStatus(r.get(0) + "…");
    }

    @Override
    public void onEvent(int tipo, Bundle b) {
    }
  }

  // ---------- OLHOS (CÂMERA) ----------
  private void olhar(String pergunta) {
    fotoPergunta = pergunta;
    if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
      requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
      setStatus("Autorize a câmera, chefe.");
      return;
    }
    Visao.apagar(this, fotoUri);
    fotoUri = Visao.criarFoto(this);
    if (fotoUri == null) {
      responder("Não consegui preparar a foto, chefe. Sem espaço ou sem acesso às imagens.");
      return;
    }
    Intent i = new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
    i.putExtra(android.provider.MediaStore.EXTRA_OUTPUT, fotoUri);
    i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
    try {
      Escuta.pausar(this);
      startActivityForResult(i, REQ_FOTO);
      setStatus("Aponte e tire a foto, chefe.");
      tela.reator.estado(Reator.OUVINDO);
      falar("Mostre.");
    } catch (Exception e) {
      Visao.apagar(this, fotoUri);
      fotoUri = null;
      responder("Não achei nenhum app de câmera, chefe. Meus olhos estão fechados.");
    }
  }

  private void tirouFoto(int resultado) {
    final Uri u = fotoUri;
    final String pergunta = fotoPergunta == null ? "o que é isso?" : fotoPergunta;
    fotoUri = null;
    if (resultado != RESULT_OK || u == null) {
      Visao.apagar(this, u);
      tela.reator.estado(Reator.PARADO);
      setStatus(PRONTO);
      return;
    }
    try {
      historico.put(new JSONObject().put("role", "user").put("content", "[mostrei uma foto pela câmera] " + pergunta));
    } catch (JSONException ignorado) {
      return;
    }
    ocupado = true;
    setStatus("Analisando…");
    tela.reator.estado(Reator.PENSANDO);
    final String k = chave();
    new Thread(() -> {
      String resposta = null;
      String erro = null;
      try {
        String jpeg = Visao.preparar(this, u);
        if (jpeg == null) erro = "A foto não chegou, chefe. Tente de novo.";
        else resposta = Visao.analisar(this, k, jpeg, pergunta);
      } catch (UnknownHostException | SocketTimeoutException e) {
        erro = "Parece que estou sem internet, chefe.";
      } catch (Exception e) {
        erro = e.getMessage() == null ? "Não consegui analisar a foto." : e.getMessage();
      }
      Visao.apagar(this, u);
      final String r = resposta;
      final String er = erro;
      ui.post(() -> terminar(r, er));
    }).start();
  }

  @Override
  public void onRequestPermissionsResult(int pedido, String[] permissoes, int[] resultados) {
    super.onRequestPermissionsResult(pedido, permissoes, resultados);
    if (pedido != REQ_CAMERA) return;
    if (resultados.length > 0 && resultados[0] == PackageManager.PERMISSION_GRANTED && fotoPergunta != null) {
      olhar(fotoPergunta);
    } else {
      responder("Sem a câmera eu não enxergo nada, chefe.");
    }
  }

  // ---------- PROATIVO ----------
  /** O alarme do resumo abriu a tela: o ULTRON fala primeiro. */
  private void resumoProativo(Intent it) {
    String tipo = it.getStringExtra("tipo");
    it.setAction(null); // não repete se a tela girar
    if (Build.VERSION.SDK_INT >= 27) {
      setShowWhenLocked(true);
      setTurnScreenOn(true);
    }
    if (ocupado || chave().isEmpty()) return;
    pararFala();
    balao(Proativo.titulo(tipo), false, false);
    pensar(Proativo.pedido(this, tipo));
  }

  // ---------- FALAR ----------
  @Override
  public void onInit(int s) {
    if (s != TextToSpeech.SUCCESS) return;
    int r = tts.setLanguage(new Locale("pt", "BR"));
    ttsPronto = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
    tts.setPitch(0.8f); // voz grave
    tts.setSpeechRate(0.95f); // fala calma
    tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
      @Override
      public void onStart(String id) {
      }

      @Override
      public void onDone(String id) {
        ui.post(MainActivity.this::acabouDeFalar);
      }

      @Override
      public void onError(String id) {
        ui.post(() -> tela.reator.estado(Reator.PARADO));
      }
    });
  }

  private void acabouDeFalar() {
    tela.reator.estado(Reator.PARADO);
    if (Interrupcao.ligada(this)) {
      Interrupcao.parar();
      if (!ouvirDepois) Escuta.retomar(this); // o modo escuta volta (ficou pausado enquanto eu falava)
    }
    if (ouvirDepois && !ocupado) {
      ouvirDepois = false;
      ui.postDelayed(this::ouvir, 300);
    }
  }

  private void pararFala() {
    Interrupcao.parar();
    ouvirDepois = false;
    if (tts != null) tts.stop();
    Voz.parar();
    VozPropria.parar();
  }

  /** Você disse "chega", "pera" ou "Ultron" enquanto eu falava: calo na hora e escuto. */
  private void interrompido() {
    pararFala();
    tela.reator.estado(Reator.PARADO);
    setStatus("Pode falar, chefe");
    ui.postDelayed(this::ouvir, 250); // dá tempo do microfone da interrupção soltar
  }

  private void falar(String texto) {
    if (Interrupcao.ligada(this) && !despertando) { // enquanto falo, continuo ouvindo para você poder me cortar
      Escuta.pausar(this);
      Interrupcao.comecar(this, this::interrompido);
    }
    if (VozPropria.ativa(this)) { // a voz dele mesmo, offline
      tela.reator.estado(Reator.FALANDO);
      VozPropria.falar(this, texto, despertando, this::acabouDeFalar, () -> falarSemPropria(texto));
      return;
    }
    falarSemPropria(texto);
  }

  private void falarSemPropria(String texto) {
    if (!Voz.ativa(this) || VozPropria.forcaGoogle(this)) {
      falarGoogle(texto);
      return;
    }
    tela.reator.estado(Reator.FALANDO);
    Voz.falar(this, texto, this::acabouDeFalar, motivo -> {
      if (!avisouVoz) {
        avisouVoz = true;
        balao("Voz do ElevenLabs indisponível (" + motivo + "). Usando a voz do Google.", false, true);
      }
      falarGoogle(texto);
    });
  }

  private void falarGoogle(String texto) {
    if (!ttsPronto) {
      tela.reator.estado(Reator.PARADO);
      return;
    }
    tela.reator.estado(Reator.FALANDO);
    tts.setLanguage(new Locale("pt", "BR"));
    tts.speak(texto, TextToSpeech.QUEUE_FLUSH, null, "jarvis");
  }

  // ---------- DESPERTADOR QUE CONVERSA ----------
  /** Tocou na notificação da pergunta do dia: pergunta em voz alta e já fica ouvindo a resposta. */
  private void perguntaDoDia() {
    String q = Pergunta.pendente(this);
    if (q == null) q = Pergunta.fazer(this);
    ouvirDepois = true;
    responder(q);
  }

  private void despertar() {
    if (Build.VERSION.SDK_INT >= 27) {
      setShowWhenLocked(true);
      setTurnScreenOn(true);
    }
    Despertar.tocou(this); // marca o de amanhã (ou desliga, se era uma vez só)
    if (despertando) return;
    despertando = true;
    tentativasDespertar = 0;
    android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
    if (am != null) volumeAlarmeAntes = am.getStreamVolume(android.media.AudioManager.STREAM_ALARM);
    if (ttsPronto) {
      tts.setAudioAttributes(new android.media.AudioAttributes.Builder()
          .setUsage(android.media.AudioAttributes.USAGE_ALARM)
          .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build());
    }
    insistir();
  }

  /** Mais uma tentativa: volume mais alto e frase mais irônica; na 6ª toca o alarme de verdade. */
  private void insistir() {
    if (!despertando) return;
    tentativasDespertar++;
    android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
    if (am != null) {
      int max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_ALARM);
      am.setStreamVolume(android.media.AudioManager.STREAM_ALARM,
          Math.min(max, Math.round(max * (0.45f + 0.13f * tentativasDespertar))), 0);
    }
    if (tentativasDespertar > 5) {
      try {
        android.net.Uri som = android.media.RingtoneManager.getDefaultUri(android.media.RingtoneManager.TYPE_ALARM);
        toqueAlarme = android.media.RingtoneManager.getRingtone(this, som);
        if (Build.VERSION.SDK_INT >= 28) toqueAlarme.setLooping(true);
        toqueAlarme.setAudioAttributes(new android.media.AudioAttributes.Builder()
            .setUsage(android.media.AudioAttributes.USAGE_ALARM).build());
        toqueAlarme.play();
      } catch (Exception ignorado) {
        // sem toque
      }
      setStatus("Toque no holograma para parar");
      return;
    }
    String frase = Despertar.frase(tentativasDespertar);
    balao(frase, false, false);
    ouvirDepois = true;
    if (VozPropria.ativa(this)) {
      tela.reator.estado(Reator.FALANDO);
      VozPropria.falar(this, frase, true, this::acabouDeFalar, () -> despertarGoogle(frase));
    } else {
      despertarGoogle(frase);
    }
  }

  private void despertarGoogle(String frase) {
    if (ttsPronto) {
      tela.reator.estado(Reator.FALANDO);
      tts.setLanguage(new Locale("pt", "BR"));
      tts.speak(frase, TextToSpeech.QUEUE_FLUSH, null, "despertar");
    } else {
      acabouDeFalar();
    }
  }

  /** Respondeu (ou tocou no holograma): para tudo, volta o volume e dá o resumo da manhã. */
  private void acordou() {
    despertando = false;
    if (toqueAlarme != null) {
      toqueAlarme.stop();
      toqueAlarme = null;
    }
    android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
    if (am != null && volumeAlarmeAntes >= 0) am.setStreamVolume(android.media.AudioManager.STREAM_ALARM, volumeAlarmeAntes, 0);
    if (ttsPronto) {
      tts.setAudioAttributes(new android.media.AudioAttributes.Builder()
          .setUsage(android.media.AudioAttributes.USAGE_ASSISTANT)
          .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build());
    }
    String bom = tentativasDespertar > 3 ? "Finalmente. Bom dia, chefe." : "Bom dia, chefe.";
    if (chave().isEmpty()) {
      responder(bom);
      return;
    }
    balao(bom + " Montando seu resumo.", false, false);
    pensar(Proativo.pedido(this, "manha"));
  }

  // ---------- TRADUTOR AO VIVO ----------
  private void traduzirVez(String texto) {
    final boolean doPortugues = Tradutor.vezPortugues;
    ocupado = true;
    setStatus("Traduzindo…");
    tela.reator.estado(Reator.PENSANDO);
    final String k = chave();
    new Thread(() -> {
      String r = null, erro = null;
      try {
        r = Tradutor.traduzir(k, texto, doPortugues);
      } catch (Exception e) {
        erro = e.getMessage() == null ? "a tradução falhou" : e.getMessage();
      }
      final String traducao = r, er = erro;
      ui.post(() -> {
        ocupado = false;
        setStatus(PRONTO);
        if (traducao == null) {
          balao("Não consegui traduzir: " + er + ". Repita, chefe.", false, true);
          tela.reator.estado(Reator.PARADO);
          return;
        }
        balao(traducao, false, false);
        // fala no idioma de quem vai ouvir e depois ouve a outra pessoa no idioma dela
        Tradutor.vezPortugues = !doPortugues;
        idiomaOuvir = Tradutor.idiomaDaVez();
        ouvirDepois = true;
        if (!ttsPronto) {
          acabouDeFalar();
          return;
        }
        tela.reator.estado(Reator.FALANDO);
        int ok = tts.setLanguage(doPortugues ? Tradutor.local : new Locale("pt", "BR"));
        if (ok == TextToSpeech.LANG_MISSING_DATA || ok == TextToSpeech.LANG_NOT_SUPPORTED) {
          balao("A voz em " + Tradutor.nome + " não está instalada no celular. Instale em Configurações, Idiomas, "
              + "Saída de texto para fala.", false, true);
        }
        tts.speak(traducao, TextToSpeech.QUEUE_FLUSH, null, "traducao");
      });
    }).start();
  }
}
