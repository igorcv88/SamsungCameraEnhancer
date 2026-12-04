# R12 — modo tardio e use case de gravação

## R11 físico

Foram lidas as 3.754 linhas de `SCE_R11.txt` (SHA-256 `5b5cab61016be6f9d2f23977eceaf41ce349090818a89bcf7e3f81130b23ceae`). A gravação do braço intent 1 tem três amostras Core2, linhas 630, 830 e 1031, e 59,63 FPS por delta de frames e timestamps. O controle intent 3 tem três, linhas 2824, 3034 e 3234, e 59,76 FPS. Ambos mantiveram 16,62 ms, margem 20, modo 103, 3840×2160, HEVC e configuração de 120 Mbps. O usuário não percebeu ganho cromático.

O nível de preto reportado foi 256,75 em gravação no braço e 64,0625 no controle. A separação já aparece durante prévia, quando os dois submetiam intent 1. O white level reportado foi 1023 nos dois braços. A comparação não isola causalmente a diferença de nível de preto nem comprova uma mudança de escala RAW. `transformSwIsp` e `gainsSwIsp` aparecem juntos em uma das amostras Core2 de gravação no braço e em nenhuma das três no controle. A ausência não é zero e não dá base para fixar matrizes ou preencher os parâmetros faltantes. Nem black level nem curva tonal são escritos. As três capturas da Galeria mostram Controle e Novo em 2160×3840, HEVC/AAC, 60 fps, e o exportado Snapchat em 1440×2560, HEVC/AAC, 30 fps. Nos frames exibidos, Controle e Novo não mostram uma aproximação clara à referência Snapchat; enquadramento e expressão diferem. As capturas não permitem uma medição de cor ou inspeção de VUI. A dimensão QHD se refere à saída exportada, separada da configuração do encoder original observada nos logs anteriores.

## Braços

JADX via REA confirmou `CamDeviceImpl.u0` passando o parâmetro serializado a `SemCameraParameter.a`, que chama o método resolvido por `PdkUtil` sobre o CameraDevice. A chave de request percorre outra fronteira, `CameraMetadataNative` na cópia de CaptureRequest. O braço de modo tardio mantém setup proprietário e sessão em modo 3. Ghidra via REA confirmou a tabela JNI separada do `SecEffectProcessor` e o carregamento do PDK nativo. A rota direta UHD verificada fisicamente não mostrou encaminhamento por esse processador. Evidências REA `ev_1382abaeaadc739c97ac02a498c450034e1f52d06347bcdcf3195da6b65e6367`, `ev_76fb26f58ed2c16adbe0b6eae7c4fd6b4d61c89599767bced146b375e5b2be1c` e `ev_7e452e81850238e4ddaf6906034396f99e3f040c8c45a9f547ffb52c570e0e92`.

| Perfil | Única diferença em relação ao Tardio 1 |
| --- | --- |
| Tardio 1 | Controle. |
| R12 · Shooting mode 1 tardio | Escreve somente `shootingMode=1` nos bursts repetidos de prévia e gravação. O parâmetro de setup continua 3, assim como o intent nativo e as saídas. |
| R12 · Stream VIDEO_RECORD | Substitui somente o use case do output UHD do recorder (`0x410000 → 3`) antes da configuração. A cópia mantém a superfície original e reaproveita as demais saídas, executor, callback e parâmetros da sessão. O valor 3 é o uso padrão de gravação anunciado pela câmera frontal no dump de capacidades. |

Os braços preservam a base AE [60,60] e cliente tardio 4 quando armados. A admissão usa a câmera frontal, firmware e APK exatos, sessão SDR regular e superfície UHD. O braço de stream faz consulta de suporte da configuração candidata antes de enviar. Ausência de suporte, tamanho indefinido ou formato inesperado resultam em skip. O experimento não reapresenta automaticamente uma sessão depois de um erro do framework. Modo, cadência ou estabilização ainda podem mudar como efeito do HAL nas sessões experimentais, motivo para comparar sempre com o controle. O use case é uma entrada da escolha de pipeline, modo do sensor e tuning por stream, enquanto a configuração de cor final é um resultado do pipeline. [Contrato Android de stream use case](https://developer.android.com/reference/android/hardware/camera2/params/OutputConfiguration#setStreamUseCase(long))

## Validação em uma rodada

Use a mesma cena frontal, UHD60 SDR HEVC, referência neutra e colorida e movimento curto repetível. Grave três originais, um por perfil acima, e faça force-stop após selecionar cada perfil. Observe a prévia e preserve os MP4 originais. Inicie a coleta antes da primeira abertura.

```sh
su -c "logcat -b main -v threadtime -T 1 SCEAudit:I '*:S'" > /sdcard/Download/SCE_R12.txt
```

- Modo tardio: confirme nos requests enviados modo 1, intent original e use case `0x410000`; compare o modo reportado pelo HAL. Um resultado persistente em modo 3 limita a conclusão ao tratamento observado.
- Stream: confirme `stream_probe_requested use_case=3`, sessão configurada e a mesma identidade de Surface entre Camera2 e MediaRecorder dentro da gravação. Um skip não mede efeito cromático.
- Nos três clipes, compare timestamps do sensor e PTS, codec, resolução, bitrate, margem 20 e modo 103, estabilização visível e nitidez. Compare black level, matrizes e ganhos apenas nas amostras presentes e correspondentes a cada fase. Faça um clipe traseiro curto com um braço escolhido para validar fisicamente que o perfil frontal não foi aplicado à traseira.

## R12 physical result and R13 application correction

The late mode 1 request reached the HAL, but the gallery reported 29 FPS and the user reported severe stabilization regression. Retire that arm as a color solution. The standard VIDEO_RECORD stream arm did not reach Camera2: SCE_R12.txt line 1591 logged a generic skip, and line 1594 still shows 0x410000. The prior skip message conflated several guards and the support query; it does not establish that the query was even reached. Lines 1583–1587 show the native recorder configured 3840x2160 at 60 FPS while the persistent Surface is still 1x1. After configuration the same Surface is UHD. This is a concrete candidate for the early rejection.

R13 tracks successful MediaRecorder size, frame-rate and input-surface setters, clears their association on reset/release, and admits only the exact observed native UHD60 recorder Surface. A provisional 1x1 size is accepted only with that independent proof. The single recorder output is copied and verified as use case 3. The support query is logged separately; the explicit opt-in experimental arm submits the exact candidate once even if the advisory query reports false/unavailable, allowing actual framework/HAL admission to decide. No forced HAL success, no automatic retry, no changes to auxiliary outputs. A true refusal is a negative compatibility result, not an application success. The post-configuration UHD check remains mandatory before late requests. Early admission skips preserve Tardio 1 and explicitly log the reason; the primary change is actual dispatch, not fallback. If the session fails, select Tardio 1 and restart the camera. Verify stream_probe_recorder_verified, stream_probe_support_query, stream_probe_requested use_case=3, actual session_output use_case=3 and burst_submitted; then measure cadence, stabilization and color.

## R13 physical result and R14 session-preservation correction

SCE_R13.txt lines 821–829 show the R13 early session_shape skip, original recorder use case 0x410000, and the late Tardio 1 fallback. Thus the improved contrast or warmer chest/lip appearance reported in the gallery is not evidence for the stream probe; the user reported the face still washed out. No fresh verified Tardio 1 control recording is identified in this log: the later record bursts are isp_late_mode. In the fallback record, dynamicBlackLevel=256.5, exposure 16.622331 ms, frame duration 16.771752 ms, ISO 76–85 in representative samples, margin 20, operation mode 103. Changes in automatic exposure/white balance remain plausible confounders.

The previous admission rejected every non-null session color space. This is a likely explanation of session_shape, not yet physically confirmed. R14 preserves the named session color space via the API 34 getter/setter, copies ALL OutputConfigurations before propagation, validates the copied outputs equal the original before the single recorder use-case write, preserves the input prohibition, executor, callback, session parameters and recorder Surface. Separately logs environment, input, original color space, copy mismatch and support query. Only use case 0x410000 -> 3 is intended to change. Require actual session_output use_case=3 before judging visual results. No new color grading or other camera mutations.

## R15 — fixes based on R14 full-system trace

At 15:55:03.559 the record-stop path sends recordingTrigger=1. SCE_R14_FULL.txt lines 36392–36415 show the one-shot request retains cameraClient=0 and AE [15,60], then CameraService detects session tag 0x8129005f changed and enters reconfigureCamera. The subsequent repeating preview is client=4/AE[60,60] again (line 36477); the device cannot drain and emits error 4 after 5s (38323–38345). This is a concrete inconsistency, not proof of the entire HAL failure mechanism. Align non-repeating video requests only after a late profile has successfully submitted repeating client 4, under the same live generation; preserve recordingTrigger, intent, targets, and all other metadata. No forced abort/flush or delay. Confirm at least two consecutive videos without force-stop and no mid-stop cameraClient reconfigure. Compare with module disabled if still failing.

R14 confirmed SRGB and exact UHD recorder identity, but setColorSpace on the replacement changed output index 0. Native log 7610–7619 shows the original individual streams have color_space=-1. Android 17 AOSP SessionConfiguration.setColorSpace propagates the setting to all outputs. R15 copies the original integer mColorSpace directly on the disposable session, leaving every copied output unchanged except the recorder use case. Runtime field type and all prior equality checks remain mandatory; no global color setting change. Require actual use_case=3 in session_output and HAL logs, not merely a selected profile.

New native evidence at line 7574: isSamsungSelfieToneTo3rdParty=true in ScenarioManager::CheckEnableCondition. Investigate this path in /vendor/lib64/unihal_scenario.so when REA/Work is available. Do not infer that this flag alone causes the observed color.
