# R11 — experimento de capture intent no ISP frontal

## R10 reconciliado

A leitura percorreu as 1.043 linhas de `SCE_R10.txt`, SHA-256 `a7d15883c8faa7b8616ba34c54464c3772e1fec989d14e99735b9d7486d67fae`. Foram 18 blocos de metadados completos: oito resultados, oito requests correspondentes, um BUILD e um SUBMIT_OK. O log contém uma execução Snapchat. A Samsung usada na comparação é a do R9.

- As 43 importações das linhas 114–1040 são 2560×1440, formato 34, dataspace `146931712`, reader `dd5d02a`, contexto `490c131` e textura OES 1. O timestamp da primeira importação na linha 114 é idêntico ao timestamp do sensor na linha 150. A linha 60 mostra a única saída PRIVATE 2560×1440 da sessão, superfície `3f29e1b`. A captura já começa com o app em execução e não traz `getSurface` do reader PRIVATE; o elo com essa saída é sustentado pelo tamanho, formato e timestamp, sem igualdade direta de identidade Java nesse trecho.
- A prévia usa `b08f94a` com programa 3. A entrada HEVC original `8ff0499` está ligada à janela `5d4560d`, programa 4. Ambas amostram OES 1 com low light 0. A outra janela que usa programa 4 antes da criação do encoder não é a entrada original.
- Sete resultados durante o intervalo a partir da criação da entrada HEVC deram 29,96 FPS por delta de frame e timestamp. A exposição mediana foi 33,24 ms, ISO mediano 34. Todos têm client 4, shootingMode 1, captureIntent 1 e HDR retornado 0. Sete matrizes `transformSwIsp` distintas aparecem nesse recorte. Resultados e requests são analisados separadamente, pois os valores de sensor dos requests não medem cadência.

O buffer Snapchat adquirido e a saída UHD Samsung do R9 têm o mesmo dataspace nominal BT.601-625 full range. O Snapchat registra BT.709 limited range em outro ponto, sua superfície de entrada do encoder. O tipo PRIVATE/34 deixa o layout interno opaco. Os números não revelam como o driver converte o EGLImage para RGB, nem como os valores são codificados no HEVC ou interpretados na reprodução. Uma atribuição de cor a faixa/matriz exigiria valores de referência na mesma etapa, ou sinalização do bitstream e contêiner combinada com medições de pixels. Trocar sinalização apenas no encoder também não afetaria a prévia. [Dataspace AOSP](https://android.googlesource.com/platform/hardware/interfaces/+/refs/heads/main/graphics/common/aidl/android/hardware/graphics/common/Dataspace.aidl)

## Eixo isolado e critério de decisão

JADX via REA confirmou que Samsung Core2 `CamDeviceImpl.u0(SemCameraParameter)` aplica os parâmetros brutos à câmera sob lock. Portanto, o caminho usado historicamente para mudar `shootingmode` durante setup é diferente de editar a chave de uma requisição tardia. A mudança ampla para modo 1 nas rodadas anteriores alterou cadência e sinais de estabilização. Ghidra via REA confirmou que o importador Snapchat chama o caminho EGL de buffer nativo e liga o nome informado como `GL_TEXTURE_EXTERNAL_OES`. A coincidência de timestamp e o draw observado ligam a textura à importação da câmera no caso medido, mas o backend HAL/driver responsável pela conversão e pelo tuning ISP não acompanha o APK. Evidências REA `ev_1382abaeaadc739c97ac02a498c450034e1f52d06347bcdcf3195da6b65e6367` e `ev_cab83b6e79d90adfa1d6ee7e466dc84da74ab3fd71b2a18dd9d0962c6b917306`.

| Variável | Samsung Tardio 1 | Snapchat R10 | Tratamento no R11 |
| --- | --- | --- | --- |
| Intent em gravação | VIDEO_RECORD (3) | PREVIEW (1) | Mudar somente requests tardios com intent 3 para 1. Requests 1 permanecem 1. |
| Configuração inicial e shootingMode | Sessão stock, modo 3 | Modo 1 | Fixar como no controle. |
| Stream PRIVATE principal | UHD direto ao MediaRecorder, use case `0x410000` | 2560×1440 ao reader, use case 0 | Fixar como no controle. `0x410000` é a assinatura observada da rota, sem decodificação confirmada dos bits proprietários. |
| Cadência e client tardios | AE [60,60], client 4, mínimo proprietário stock | AE [15,30], client 4 | Fixar como no controle. |

O perfil opt-in **ISP experimental · Intent de prévia + Tardio 1 (UHD60)** reutiliza os limites de dispositivo, build, lente frontal, sessão regular SDR e FPS nativo do Tardio 1. Exige uma saída individual com use case `0x410000` e confere 3840×2160 após a confirmação da sessão, pois o recorder pode expor dimensões provisórias antes dela. Escreve e verifica a chave apenas na cópia de cada request de preview/gravação repetido, preservando seus targets e o setup original. O Tardio 1 continua selecionável com o comportamento anterior. Um skip de admissão torna o braço inconclusivo. Os valores fixos de HEVC, bitrate e VDIS não são alterados pelo módulo, mas os efeitos do intent sobre captura e estabilização ainda exigem medição física.

O intent é documentado como entrada da estratégia 3A. O stream use case pode participar da escolha de modo de sensor, tuning e pipeline por stream. Se o intent mudar a cor e os demais indicadores permanecerem estáveis, haverá evidência causal para o efeito do intent, com 3A como explicação possível. Se os resultados coincidirem, a próxima comparação controlada deve isolar **um** seletor de stream ou modo de setup, com teste de suporte e possibilidade de retorno ao controle. Essas duas variáveis não podem ser descartadas por um resultado nulo do intent. [CaptureRequest Android](https://developer.android.com/reference/android/hardware/camera2/CaptureRequest#CONTROL_CAPTURE_INTENT) · [OutputConfiguration Android](https://developer.android.com/reference/android/hardware/camera2/params/OutputConfiguration#setStreamUseCase(long))

### Validação física

Compare Tardio 1 e o perfil experimental com force-stop após cada seleção, mesma câmera frontal, UHD60 SDR HEVC, mesma luz, distância e uma referência neutra e outra colorida. Observe a prévia antes de gravar e guarde dois MP4 originais curtos. Inclua alguns segundos de movimento repetível. Capture o log desde antes do lançamento.

```sh
su -c "logcat -b main -v threadtime -T 1 SCEAudit:I '*:S'" > /sdcard/Download/SCE_R11.txt
```

Confirme `burst_submitted` de gravação com intent 1 no braço e 3 no controle, mais o intent dos resultados Core2. Compare timestamps de sensor e PTS do arquivo, HEVC, resolução, bitrate, sinais VDIS 20/103, enquadramento e estabilização visível. Compare cor da prévia e do arquivo com exposição, AWB e `transformSwIsp` das amostras correspondentes. Se só o request mudar, o resultado de intent divergir, a cadência cair ou a estabilização regredir, mantenha o Tardio 1. Uma mudança de cor com exposição ou AWB diferente deve ser descrita como efeito do braço nessas condições, sem atribuição imediata a uma matriz.

## Linha independente — Snapchat FHD60 com VDIS Samsung

Existe um ponto SDK concreto para testar, mas a combinação FHD60 + VDIS nesta sessão e a equivalência cromática permanecem hipóteses. Esta avaliação não adiciona hooks de mutação ao Snapchat no PR #4.

| Camada | Ponto de intervenção para uma linha separada | Verificação |
| --- | --- | --- |
| Samsung SDK | `lgo0.e(y1b)` seleciona VIDEO_VDIS_MODE_ON/OFF sob a flag de suporte, e `y5k0.A` deduplica e chama `SCameraCaptureProcessor.setCameraConfigParameter`. O override encaminha o modo ao delegador Samsung. Testar no caminho original antes da deduplicação, mantendo o mesmo builder; o EIS público em `kdh0.e` é outro caminho. | Comparar 30 stock e 30 VDIS, com cor, dataspace, crop, movimento e resultado proprietário. Confirmar o delegador concreto e o modo retornado antes de avaliar desempenho. |
| Sensor e sessão | Em `l601.a`, o objeto de faixa escreve `CONTROL_AE_TARGET_FPS_RANGE`. Selecionar [60,60] antes de configurar a sessão e nos repeats se a combinação estiver anunciada; medir primeiro com VDIS OFF. Tentar manter client 4, modo 1, intent 1, use case 0 e PRIVATE original. Se RAW e YUV/JPEG impedirem 60 com esse conjunto, cada redução de stream ou dimensão é outro braço. | Exigir timestamps únicos de sensor perto de 16,7 ms e confirmar exposição máxima compatível. A capacidade [60,60] isolada da lente não prova que a combinação com VDIS é viável. |
| Renderização | Manter a cadeia reader → HardwareBuffer → EGLImage/OES → shader original, o dataspace do buffer e os ajustes cromáticos atuais. Seguir fila, descarte, render e timestamps EGL de apresentação para localizar limites de 30. Atualizar agendamento somente onde a fila ou a superfície original limitar a cadência. | Demonstrar que buffers únicos produzidos pelo sensor chegam ao encoder com timestamps monotônicos. Verificar preview e vídeo, crop e sincronismo de áudio. |
| Codec e arquivo | Configurar 60 FPS apenas para a primeira sessão HEVC 1920×1080 de entrada por superfície após provar que a origem entrega 60. Conservar sinalização de cor, perfil e medição de bitrate como variáveis do teste. O transcoder/exportador posterior é uma etapa separada e pode reduzir a cadência. | Verificar PTS e quadros únicos no MP4 original e, separadamente, no exportado. Conferir HEVC, dimensões, bitrate, VUI e `colr`. |

A sequência causal é **30 stock → 30 com VDIS**, em paralelo a **30 stock → 60 sem VDIS**. Combine VDIS e 60 só após ambos os braços funcionarem isoladamente. Preserve shader, uniforms, dataspace e transformações cromáticas originais. A equivalência precisa ser testada por cena e faixa de luz, pois a exposição próxima de 33 ms do R10 não cabe em frames de 16,7 ms. Se a taxa ou o VDIS exigirem mudar o ISP ou se a cor divergir, os três objetivos ainda não foram atingidos.

Evidências JADX via REA: seletor VDIS `ev_6b5f03d956b75d1df0e9983f2029cd10b6591babc611593ffc9a7a7874711aa4`, chamada deduplicada `ev_d6c9a9114d4c0f931aae639b0978019bd4d7350cd20f934be92c03bace07dc7a`, delegação Samsung `ev_b1b0c17692d5e012c391a785f1b94479fa49a18a23f7701f13ccbd765f099e63`, EIS público `ev_0597d40d11986588dcd9a8355a3bca966dbb07ae58667234a82d345c0fbc78b3` e seletor de FPS `ev_9c5573dfcab926cf9d43b641376a6240c1183f0604df21e4acf2dd4c81722c90`.
