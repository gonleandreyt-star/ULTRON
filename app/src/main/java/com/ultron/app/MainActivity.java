package com.ultron.app;

import android.app.Activity;
import android.app.AlertDialog;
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
import java.util.Locale;

public class MainActivity extends Activity implements TextToSpeech.OnInitListener {


  private static final int REQ_VOZ = 7;
  private static final int REQ_RESPOSTA = 8;
  private static final String PRONTO = "Toque no holograma ou diga Ultron";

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
    saudar();
    chamadoDeVoz(getIntent());
    if (AvisoService.RESPONDER.equals(getIntent().getAction())) {
      ui.postDelayed(() -> perguntarResposta(getIntent()), 600);
    } else if (chave().isEmpty()) {
      pedirChave();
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
    else if (AvisoService.RESPONDER.equals(intent.getAction())) perguntarResposta(intent);
    else if (intent.hasExtra("pedido")) pedidoDoPainel(intent);
  }

  @Override
  protected void onResume() {
    super.onResume();
    EraDeUltron.aplicar(this);
    if (tela != null) tela.atualizarClima(false);
    Escuta.garantir(this);
    // procura versão nova sozinho (no máximo a cada 6 horas), só mostrando, sem falar
    ui.postDelayed(() -> Atualizador.verificar(this, false, t -> balao(t, false, false)), 5000);
  }

  @Override
  protected void onDestroy() {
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
    if (ocupado) return;
    if (chave().isEmpty()) {
      pedirChave();
      return;
    }
    pararFala();
    Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR");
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
    if (pedido != REQ_VOZ) return;
    setStatus(PRONTO);
    tela.reator.estado(Reator.PARADO);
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
        responder(local);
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
    if (r != null && r.startsWith("Modo escuta ativado") && !Settings.canDrawOverlays(this)) {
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
        r[0] = comandoLocal(cmd);
      } finally {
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
    if (ouvirDepois && !ocupado) {
      ouvirDepois = false;
      ui.postDelayed(this::ouvir, 300);
    }
  }

  private void pararFala() {
    ouvirDepois = false;
    if (tts != null) tts.stop();
    Voz.parar();
  }

  private void falar(String texto) {
    if (!Voz.ativa(this)) {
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
    tts.speak(texto, TextToSpeech.QUEUE_FLUSH, null, "jarvis");
  }
}
