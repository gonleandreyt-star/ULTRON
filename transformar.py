# Transforma o código do JARVIS no ULTRON (roda na receita, depois de copiar os arquivos).
# Troca pacote, nomes, tratamento e cores, e faz os ajustes que só o ULTRON tem.
import glob, re
trocas = [
    ("package com.jarvis.pessoal;", "package com.ultron.app;"),
    ("com.jarvis.pessoal.", "com.ultron.app."),
    ("jarvis[,", "(?:jarvis|ultron)[,"),
    ("J.A.R.V.I.S.", "U.L.T.R.O.N."), ("JARVIS", "ULTRON"), ("Jarvis", "Ultron"),
    ("senhor", "chefe"), ("Senhor", "Chefe"),
    ("#4FD8FF", "#FF3B30"), ("#1D9FD6", "#B3261E"), ("#BFF1FF", "#FFD0CC"), ("#030912", "#1E0303"),
    ("#0A1626", "#330707"), ("#1B3A57", "#8A1C1C"), ("#12324D", "#5C1010"), ("#0E2A44", "#4D0C0C"),
    ("#0B2238", "#520A0A"), ("#6F93AA", "#E07A72"), ("#E6F6FF", "#FFECEC"),
    ("79, 216, 255", "255, 59, 48"), ("10, 22, 38", "70, 10, 10"), ("29, 159, 214", "179, 38, 30"),
]
for arq in glob.glob("app/src/main/java/com/ultron/app/*.java"):
    s = open(arq, encoding="utf-8").read()
    for a, b in trocas:
        s = s.replace(a, b)
    if arq.endswith("AvisoService.java") and "Espera.chegou" not in s:
        # o ULTRON também anota os valores dos bancos para o controle de gastos
        s = s.replace('if (cat != null && importante) guardarResumo(this, cat, nomeApp, quem, texto);',
                      'if (cat != null && importante) guardarResumo(this, cat, nomeApp, quem, texto);\n'
                      '    if ("banco".equals(cat)) Financas.registrar(this, nomeApp, quem, texto);')
        # o ULTRON espera mensagens de alguém ("me avisa quando a Maria responder") e vibra no silencioso
        s = s.replace('  static String comando(Context c, String fala) {\n',
                      '  static String comando(Context c, String fala) {\n'
                      '    String espera = Espera.comando(c, fala);\n'
                      '    if (espera != null) return espera;\n')
        s = s.replace('    // fica quieto no silencioso, no vibrar e durante ligações\n',
                      '    AudioManager som = (AudioManager) getSystemService(AUDIO_SERVICE);\n'
                      '    boolean quieto = som != null && (som.getRingerMode() != AudioManager.RINGER_MODE_NORMAL\n'
                      '        || som.getMode() != AudioManager.MODE_NORMAL);\n'
                      '    String esperada = Espera.chegou(this, sbn, nomeApp, quem, onde, texto, acao != null, vigiado, quieto);\n'
                      '    if (esperada != null) {\n'
                      '      if (pronto && !quieto) tts.speak(esperada, TextToSpeech.QUEUE_ADD, null, acao != null ? "resp|" + quem : sbn.getKey());\n'
                      '      return;\n'
                      '    }\n'
                      '    // fica quieto no silencioso, no vibrar e durante ligações\n')
    if arq.endswith("Escuta.java"):
        s = re.sub(r'private static final String GRAMATICA =.*?;',
                   'private static final String GRAMATICA = "[\\"ultron\\", \\"ultra\\", \\"ultras\\", \\"ultrom\\", \\"oi ultra\\", \\"[unk]\\"]";',
                   s, flags=re.S)
        s = re.sub(r'private static final String\[\] PALAVRAS = \{.*?\};',
                   'private static final String[] PALAVRAS = {"ultron", "ultra", "ultras", "ultrom"};',
                   s, flags=re.S)
    open(arq, "w", encoding="utf-8").write(s)
print("ULTRON pronto:", sorted(glob.glob("app/src/main/java/com/ultron/app/*.java")))

# ---------- controle total do celular (Controle, Ajustes, Notificacoes) ----------
import os
manifesto = "app/src/main/AndroidManifest.xml"
m = open(manifesto, encoding="utf-8").read()
for perm in ["android.permission.WRITE_SETTINGS", "android.permission.ACCESS_NOTIFICATION_POLICY",
             "android.permission.MANAGE_EXTERNAL_STORAGE", "android.permission.READ_EXTERNAL_STORAGE",
             "android.permission.VIBRATE", "android.permission.RECEIVE_BOOT_COMPLETED",
             "android.permission.USE_EXACT_ALARM", "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS"]:
    if perm not in m:
        m = m.replace("<queries>", '<uses-permission android:name="%s" />\n    <queries>' % perm, 1)
if ".Controle" not in m:
    m = m.replace("</application>", """    <service
            android:name=".Controle"
            android:exported="false"
            android:label="ULTRON - controle de apps"
            android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE">
            <intent-filter>
                <action android:name="android.accessibilityservice.AccessibilityService" />
            </intent-filter>
            <meta-data android:name="android.accessibilityservice" android:resource="@xml/controle" />
        </service>
    </application>""", 1)
# ---------- ULTRON proativo (resumos e alertas sozinho) e olhos (câmera) ----------
if "SCHEDULE_EXACT_ALARM" not in m:
    m = m.replace("<queries>", '<uses-permission android:name="android.permission.SCHEDULE_EXACT_ALARM" android:maxSdkVersion="32" />\n    <queries>', 1)
if "android.speech.RecognitionService" not in m:
    # ouvir sem janela: precisa enxergar o serviço de voz do Google; e a câmera para os olhos
    m = m.replace("<queries>", """<queries>
        <intent><action android:name="android.speech.RecognitionService" /></intent>
        <intent><action android:name="android.media.action.IMAGE_CAPTURE" /></intent>""", 1)
if ".Proativo" not in m:
    m = m.replace("</application>", """    <receiver
            android:name=".Proativo"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.BOOT_COMPLETED" />
                <action android:name="android.intent.action.MY_PACKAGE_REPLACED" />
            </intent-filter>
        </receiver>
    </application>""", 1)
if ".Mente" not in m:
    # mente própria: o Android chama o ULTRON de tempos em tempos para pensar sozinho
    m = m.replace("</application>", """    <service
            android:name=".Mente"
            android:exported="false"
            android:permission="android.permission.BIND_JOB_SERVICE" />
    </application>""", 1)
open(manifesto, "w", encoding="utf-8").write(m)
print("ULTRON proativo, olhos e mente própria registrados no manifesto")
os.makedirs("app/src/main/res/xml", exist_ok=True)
os.makedirs("app/src/main/res/values", exist_ok=True)
open("app/src/main/res/xml/controle.xml", "w", encoding="utf-8").write("""<?xml version="1.0" encoding="utf-8"?>
<accessibility-service xmlns:android="http://schemas.android.com/apk/res/android"
    android:accessibilityEventTypes="typeWindowStateChanged|typeWindowContentChanged|typeWindowsChanged"
    android:accessibilityFeedbackType="feedbackGeneric"
    android:accessibilityFlags="flagDefault|flagIncludeNotImportantViews|flagReportViewIds|flagRetrieveInteractiveWindows"
    android:canRetrieveWindowContent="true"
    android:canPerformGestures="true"
    android:canTakeScreenshot="true"
    android:notificationTimeout="100"
    android:description="@string/controle_descricao" />
""")
open("app/src/main/res/values/textos_controle.xml", "w", encoding="utf-8").write("""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="controle_descricao">Deixa o ULTRON ver a tela e tocar, digitar, rolar e mudar configurações quando você pedir por voz.</string>
</resources>
""")

# o AvisoService avisa quando está ligado, para o ULTRON listar, abrir, responder e limpar notificações
aviso = "app/src/main/java/com/ultron/app/AvisoService.java"
if os.path.exists(aviso):
    a = open(aviso, encoding="utf-8").read()
    if "static volatile AvisoService ativo" not in a:
        a = a.replace("implements TextToSpeech.OnInitListener {\n",
                      "implements TextToSpeech.OnInitListener {\n  static volatile AvisoService ativo; // usado pelo Notificacoes\n", 1)
        a = a.replace("  public void onListenerConnected() {\n", "  public void onListenerConnected() {\n    ativo = this;\n", 1)
        a = a.replace("  private void desligar() {\n", "  private void desligar() {\n    ativo = null;\n", 1)
    if "Audios.notar" not in a:
        # anota quem mandou áudio e quando, para o ULTRON saber de quem é cada mensagem de voz
        a = a.replace("    String texto = x.toString().trim();\n",
                      "    String texto = x.toString().trim();\n    Audios.notar(this, pacote, quem, texto, sbn.getPostTime());\n", 1)
    open(aviso, "w", encoding="utf-8").write(a)
    print("AvisoService ligado ao Notificacoes e ao Audios:", a.count("ativo"), a.count("Audios.notar"))
print("Controle total do celular registrado no manifesto")

# ---------- evolução avançada: antigolpe, voz do dono, autoconserto e demonstração ----------
if os.path.exists(aviso):
    a = open(aviso, encoding="utf-8").read()
    if "RespostaAuto.chegou" not in a:
        # respostas automáticas no jeito do chefe
        a = a.replace("      if (acao != null) guardar(quem, acao);\n",
                      "      if (acao != null) guardar(quem, acao);\n"
                      "      RespostaAuto.chegou(this, sbn, pacote, quem, texto, acao);\n", 1)
        open(aviso, "w", encoding="utf-8").write(a)
    print("Respostas automáticas ligadas ao AvisoService:", a.count("RespostaAuto.chegou"))
    if "Sentinela.analisar" not in a:
        # toda mensagem que chega passa pela sentinela antigolpe
        a = a.replace("    Audios.notar(this, pacote, quem, texto, sbn.getPostTime());\n",
                      "    Audios.notar(this, pacote, quem, texto, sbn.getPostTime());\n"
                      "    Sentinela.analisar(this, pacote, quem, texto);\n", 1)
        open(aviso, "w", encoding="utf-8").write(a)
    print("Sentinela antigolpe ligada:", a.count("Sentinela.analisar"))

escuta = "app/src/main/java/com/ultron/app/Escuta.java"
if os.path.exists(escuta):
    e = open(escuta, encoding="utf-8").read()
    if "VozDono" not in e:
        # só acorda com a voz do dono (impressão de voz do Vosk)
        e = e.replace("new Recognizer(modelo, 16000.0f, GRAMATICA)", "VozDono.reconhecedor(this, modelo, GRAMATICA)", 1)
        e = e.replace("""      if (t.contains(p)) {
        acordar();
        return;
      }""", """      if (t.contains(p)) {
        if (VozDono.permite(this, json)) acordar();
        return;
      }""", 1)
        open(escuta, "w", encoding="utf-8").write(e)
    print("Voz do dono no modo escuta:", e.count("VozDono"))

m = open(manifesto, encoding="utf-8").read()
if ".UltronApp" not in m:
    # caixa-preta do autoconserto: começa antes de tudo
    m = m.replace('android:label="ULTRON"', 'android:name=".UltronApp"\n        android:label="ULTRON"', 1)
if "android.intent.category.HOME" not in m.split("<application")[0]:
    # a demonstração precisa saber qual é a tela inicial para não gravar os toques nela
    m = m.replace("<queries>", """<queries>
        <intent><action android:name="android.intent.action.MAIN" /><category android:name="android.intent.category.HOME" /></intent>""", 1)
open(manifesto, "w", encoding="utf-8").write(m)
print("Autoconserto e demonstração no manifesto:", m.count(".UltronApp"))

# modelo de impressão de voz (Vosk speaker model): fica em assets/modelo-spk
spk = "app/src/main/assets/modelo-spk"
if not os.path.exists(os.path.join(spk, "mfcc.conf")):
    try:
        import urllib.request, zipfile, io, shutil
        dados = urllib.request.urlopen("https://alphacephei.com/vosk/models/vosk-model-spk-0.4.zip", timeout=120).read()
        zipfile.ZipFile(io.BytesIO(dados)).extractall("spk_tmp")
        os.makedirs("app/src/main/assets", exist_ok=True)
        shutil.rmtree(spk, ignore_errors=True)
        shutil.move("spk_tmp/vosk-model-spk-0.4", spk)
        print("Modelo de voz do dono baixado:", os.listdir(spk))
    except Exception as erro:
        print("::warning::Não baixei o modelo de voz do dono (a trava de voz fica desligada):", erro)
