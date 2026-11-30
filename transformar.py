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

# ---------- controle de apps: registra o serviço de Acessibilidade (Controle.java) ----------
import os
manifesto = "app/src/main/AndroidManifest.xml"
m = open(manifesto, encoding="utf-8").read()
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
    open(manifesto, "w", encoding="utf-8").write(m)
os.makedirs("app/src/main/res/xml", exist_ok=True)
os.makedirs("app/src/main/res/values", exist_ok=True)
open("app/src/main/res/xml/controle.xml", "w", encoding="utf-8").write("""<?xml version="1.0" encoding="utf-8"?>
<accessibility-service xmlns:android="http://schemas.android.com/apk/res/android"
    android:accessibilityEventTypes="typeWindowStateChanged|typeWindowContentChanged"
    android:accessibilityFeedbackType="feedbackGeneric"
    android:accessibilityFlags="flagDefault|flagIncludeNotImportantViews|flagReportViewIds|flagRetrieveInteractiveWindows"
    android:canRetrieveWindowContent="true"
    android:canPerformGestures="true"
    android:notificationTimeout="100"
    android:description="@string/controle_descricao" />
""")
open("app/src/main/res/values/textos_controle.xml", "w", encoding="utf-8").write("""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="controle_descricao">Deixa o ULTRON ler a tela e tocar, digitar e rolar nos apps quando você pedir por voz.</string>
</resources>
""")
print("Controle de apps registrado no manifesto")
