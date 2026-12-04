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

## R12 physical result and fallback correction

The late mode 1 request reached Core2, but recording was about 30 FPS (frames 53–174, timestamps 545244448898018–545248481973226), optical operation mode 0 and no reported VDIS margin. The user reported severe stabilization regression. Do not use that arm as a color solution. The standard VIDEO_RECORD session was rejected before dispatch (line 1591); the previous early return also lost the late client 4/fixed AE baseline. Core2 returned client 0, black level 256.5 and mode 103. This was stock fallback, not a test of the alternative use case. Preserve stock outputs and proceed with the Tardio 1 late request path on a rejected alternative. The accepted stream case remains an opt-in experiment. No new color transformation is introduced by this correction.
