package com.ultron.app;

import android.Manifest;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognitionService;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

// CHAMADO DISCRETO: você chama pelo nome e ele NÃO abre o app. Aparece só uma bolhinha no alto da tela
// (por cima do que você estiver fazendo), ele ouve, faz e responde em voz; depois a bolha some sozinha.
// Tocar na bolha abre o app completo. Coisas que precisam da tela (câmera, tradutor) abrem o app sozinhas.
// "Quando eu te chamar não abre o app" / "abre o app quando eu te chamar" / "liga/desliga o chamado discreto".
public class Bolha {
  private static final String U = "^(?:(?:ultron|jarvis)[,\\s]+)?(?:por favor[,\\s]+)?";
  private static final Pattern LIGAR = Pattern.compile(U + "(?:(liga|ativa)(?:r)? (?:o )?chamado discreto|quando eu te chamar,? (?:nao|não) abre (?:o )?app"
      + "|(?:nao|não) abre (?:o )?app quando eu te chamar|so (?:aparece|mostra) (?:a )?bolha)[.!]*$");
  private static final Pattern DESLIGAR = Pattern.compile(U + "(?:(desliga|desativa)(?:r)? (?:o )?chamado discreto|abre (?:o )?app quando eu te chamar"
      + "|quando eu te chamar,? abre (?:o )?app)[.!]*$");
  private static final Handler UI = new Handler(Looper.getMainLooper());
  private static final int MAX_VOLTAS = 6;

  private static View vista;
  private static TextView texto;
  private static SpeechRecognizer ouvido;
  private static boolean ativa = false;
  private static int voltas = 0;
  private static final JSONArray historico = new JSONArray();
  private static long ultimaConversa = 0;

  private static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("jarvis", Context.MODE_PRIVATE);
  }

  static boolean discreto(Context c) {
    return prefs(c).getBoolean("chamado_discreto", false);
  }

  static String comando(Context c, String fala) {
    String t = Abridor.normalizar(fala.trim());
    if (LIGAR.matcher(t).find()) {
      prefs(c).edit().putBoolean("chamado_discreto", true).apply();
      return "Feito. Quando me chamar, eu respondo numa bolhinha no alto da tela, sem abrir o app."
          + (Settings.canDrawOverlays(c) ? "" : " Só preciso da permissão Exibir sobre outros apps.");
    }
    if (DESLIGAR.matcher(t).find()) {
      prefs(c).edit().putBoolean("chamado_discreto", false).apply();
      return "Certo. Quando me chamar, eu abro o app inteiro de novo.";
    }
    return null;
  }

  /** Chamado pelo modo escuta ao ouvir o nome. false = não deu (aí abre o app como antes). */
  static boolean iniciar(Context contexto) {
    final Context c = contexto.getApplicationContext();
    if (!discreto(c) || !Settings.canDrawOverlays(c)
        || c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        || !SpeechRecognizer.isRecognitionAvailable(c)) return false;
    if (prefs(c).getString("chave", "").isEmpty()) return false;
    UI.post(() -> {
      if (System.currentTimeMillis() - ultimaConversa > 5 * 60000L) limparHistorico();
      voltas = 0;
      mostrar(c);
      ouvir(c);
    });
    return true;
  }

  // ---------- a bolhinha ----------
  private static void mostrar(Context c) {
    ativa = true;
    if (vista != null) return;
    float den = c.getResources().getDisplayMetrics().density;
    LinearLayout l = new LinearLayout(c);
    l.setOrientation(LinearLayout.HORIZONTAL);
    l.setGravity(Gravity.CENTER_VERTICAL);
    int p = Math.round(12 * den);
    l.setPadding(p, Math.round(9 * den), Math.round(16 * den), Math.round(9 * den));
    GradientDrawable fundo = new GradientDrawable();
    fundo.setColor(Color.argb(235, 18, 4, 4));
    fundo.setCornerRadius(30 * den);
    fundo.setStroke(Math.round(1.5f * den), Tela.R_VIVO);
    l.setBackground(fundo);
    View ponto = new View(c);
    GradientDrawable bola = new GradientDrawable();
    bola.setShape(GradientDrawable.OVAL);
    bola.setColor(Tela.R_VIVO);
    ponto.setBackground(bola);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(Math.round(12 * den), Math.round(12 * den));
    lp.setMargins(0, 0, Math.round(10 * den), 0);
    l.addView(ponto, lp);
    ponto.animate().alpha(0.25f).setDuration(600).withEndAction(new Runnable() {
      @Override
      public void run() {
        if (vista == null) return;
        ponto.animate().alpha(ponto.getAlpha() < 0.5f ? 1f : 0.25f).setDuration(600).withEndAction(this).start();
      }
    }).start();
    texto = new TextView(c);
    texto.setTextColor(Tela.R_CLARO);
    texto.setTextSize(14);
    texto.setMaxLines(3);
    texto.setMaxWidth(Math.round(270 * den));
    l.addView(texto);
    l.setOnClickListener(v -> { // tocou: abre o app completo
      fechar(c);
      c.startActivity(new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    });
    WindowManager.LayoutParams w = new WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT);
    w.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
    w.y = Math.round(36 * den);
    try {
      ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).addView(l, w);
      vista = l;
    } catch (Exception e) {
      vista = null;
    }
  }

  private static void escrever(String s) {
    if (texto != null) texto.setText(s);
  }

  private static void fechar(Context c) {
    ativa = false;
    try {
      if (ouvido != null) ouvido.destroy();
    } catch (Exception ignorado) {
      // já fechado
    }
    ouvido = null;
    if (vista != null) {
      try {
        ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).removeView(vista);
      } catch (Exception ignorado) {
        // já saiu
      }
    }
    vista = null;
    texto = null;
    Escuta.retomar(c);
  }

  // ---------- ouvir ----------
  private static void ouvir(Context c) {
    if (!ativa) return;
    Escuta.pausar(c);
    escrever("Ouvindo…");
    try {
      if (ouvido != null) ouvido.destroy();
      ComponentName s = servicoDeVoz(c);
      ouvido = s == null ? SpeechRecognizer.createSpeechRecognizer(c) : SpeechRecognizer.createSpeechRecognizer(c, s);
      ouvido.setRecognitionListener(new RecognitionListener() {
        @Override
        public void onResults(Bundle b) {
          List<String> l = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
          String falado = l == null || l.isEmpty() ? "" : l.get(0).trim();
          if (falado.isEmpty()) fechar(c);
          else processar(c, falado);
        }

        @Override
        public void onError(int erro) {
          if (erro == SpeechRecognizer.ERROR_NO_MATCH || erro == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
            fechar(c); // não falou nada: some
            return;
          }
          // não consegui ouvir por aqui: abre o app completo, que tem outros jeitos de ouvir
          fechar(c);
          c.startActivity(new Intent(c, MainActivity.class).setAction(Escuta.ACORDAR)
              .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        }

        @Override
        public void onPartialResults(Bundle b) {
          List<String> l = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
          if (l != null && !l.isEmpty() && !l.get(0).trim().isEmpty()) escrever("› " + l.get(0));
        }

        @Override
        public void onReadyForSpeech(Bundle b) {
        }

        @Override
        public void onBeginningOfSpeech() {
        }

        @Override
        public void onRmsChanged(float v) {
        }

        @Override
        public void onBufferReceived(byte[] b) {
        }

        @Override
        public void onEndOfSpeech() {
          escrever("Pensando…");
        }

        @Override
        public void onEvent(int t, Bundle b) {
        }
      });
      Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
      i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
      i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR");
      i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
      i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, c.getPackageName());
      UI.postDelayed(() -> {
        try {
          if (ouvido != null && ativa) ouvido.startListening(i);
        } catch (Exception e) {
          fechar(c);
        }
      }, 350); // dá tempo do modo escuta soltar o microfone
    } catch (Exception e) {
      fechar(c);
    }
  }

  private static ComponentName servicoDeVoz(Context c) {
    ComponentName melhor = null;
    int nota = -1;
    for (ResolveInfo r : c.getPackageManager().queryIntentServices(new Intent(RecognitionService.SERVICE_INTERFACE), 0)) {
      if (r.serviceInfo == null || c.getPackageName().equals(r.serviceInfo.packageName)) continue;
      String p = r.serviceInfo.packageName;
      int n = p.equals("com.google.android.googlequicksearchbox") ? 3 : p.equals("com.google.android.tts") ? 2 : p.startsWith("com.google") ? 1 : 0;
      if (n > nota) {
        nota = n;
        melhor = new ComponentName(p, r.serviceInfo.name);
      }
    }
    return melhor;
  }

  // ---------- fazer e responder ----------
  private static void processar(Context c, String falado) {
    escrever("› " + falado);
    ultimaConversa = System.currentTimeMillis();
    // o que precisa da tela abre o app inteiro, já com o pedido
    if (Visao.pedido(falado) || Tradutor.ativo || Abridor.normalizar(falado).matches(".*\\b(capacete|escaneia|tradutor|traduz)\\b.*")) {
      fechar(c);
      c.startActivity(new Intent(c, MainActivity.class).putExtra("pedido", falado).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      return;
    }
    String plano = Cerebro.protocolo(c, falado);
    if (plano == null && !Localizacao.reconhece(c, falado) && !Informacoes.reconhece(falado)) {
      String local = local(c, falado);
      if (local != null) {
        guardar("user", falado);
        guardar("assistant", local);
        responder(c, local);
        return;
      }
    }
    final String pedido = plano != null ? plano : falado;
    guardar("user", pedido);
    new Thread(() -> {
      String r;
      try {
        if (plano == null && (Localizacao.reconhece(c, falado) || Informacoes.reconhece(falado))) {
          r = executar(c, falado);
        } else {
          r = Cerebro.perguntar(c, prefs(c).getString("chave", ""), recorte(), cmd -> executar(c, cmd));
        }
      } catch (Exception e) {
        r = "Tive um problema para responder: " + (e.getMessage() == null ? "erro" : e.getMessage());
      }
      final String resposta = r == null || r.isEmpty() ? "Não consegui, pergunte de outro jeito." : r;
      guardar("assistant", resposta);
      Mente.registrarConversa(c, falado, resposta);
      UI.post(() -> responder(c, resposta));
    }).start();
  }

  /** Os comandos rápidos do celular (os mesmos do app, menos os que precisam da tela). */
  private static String local(Context c, String t) {
    String r = Cerebro.comando(c, t);
    if (r == null) r = AvisoService.comando(c, t);
    if (r == null) r = Musica.tentar(c, t);
    if (r == null) r = Abridor.tentar(c, t);
    return r;
  }

  private static String executar(Context c, String cmd) {
    if (Localizacao.reconhece(c, cmd)) {
      if (c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED)
        return "sem permissão de localização";
      return Localizacao.responder(c, cmd);
    }
    if (Informacoes.reconhece(cmd)) return Informacoes.responder(c, cmd);
    final String[] r = new String[1];
    CountDownLatch pronto = new CountDownLatch(1);
    UI.post(() -> {
      try {
        Dialogo.interno = true;
        try {
          r[0] = local(c, cmd);
        } finally {
          Dialogo.interno = false;
        }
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

  private static void responder(Context c, String resposta) {
    if (!ativa) return;
    escrever(resposta);
    Proativo.dizer(c, resposta, () -> UI.post(() -> {
      if (!ativa) return;
      boolean continuar = (Cerebro.modoConversa(c) || resposta.trim().endsWith("?")) && ++voltas < MAX_VOLTAS;
      if (continuar) ouvir(c);
      else UI.postDelayed(() -> fechar(c), 2500); // deixa ler a resposta e some
    }));
  }

  // ---------- memória curta da conversa ----------
  private static synchronized void guardar(String papel, String conteudo) {
    try {
      historico.put(new JSONObject().put("role", papel).put("content", conteudo));
      while (historico.length() > 12) historico.remove(0);
    } catch (Exception ignorado) {
      // segue
    }
  }

  private static synchronized JSONArray recorte() {
    try {
      return new JSONArray(historico.toString());
    } catch (Exception e) {
      return new JSONArray();
    }
  }

  private static synchronized void limparHistorico() {
    while (historico.length() > 0) historico.remove(0);
  }
}
