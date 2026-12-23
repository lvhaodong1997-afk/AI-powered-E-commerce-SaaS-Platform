package cn.iocoder.yudao.module.tk.service.generation.pipeline;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.util.json.JsonUtils;
import cn.iocoder.yudao.module.tk.service.voice.TkQwenVoices;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

@Component
public class TkQwenTtsClient implements TkVoiceTtsClient {
    @Value("${tk.generation.qwen.worker-script:../worker/app/qwen_tts.py}")
    private String workerScript;

    @Override public String provider() { return TkTtsProviderEnum.QWEN; }
    @Override public String audioFormat() { return "mp3"; }

    @Override
    public byte[] synthesize(TkVoiceSynthesisRequest request) {
        if (request == null || StrUtil.isBlank(request.getText()) || request.getText().length() > 10000) {
            throw new IllegalArgumentException("千问配音文本为空或超过 10000 个字符");
        }
        String language = TkQwenVoices.language(request.getTargetLanguage());
        String code = TkQwenVoices.resolve(provider(), null, request.getVoiceCode(), language);
        Map<String, String> payload = new LinkedHashMap<>();
        payload.put("text", request.getText());
        payload.put("voice", code.substring("qwen_".length()));
        payload.put("language", language);
        Path output = null;
        Process worker = null;
        try {
            // Only the local worker needs the TTS credential. Never put narration or secrets in argv.
            output = Files.createTempFile("tk-qwen-", ".mp3");
            ProcessBuilder builder = new ProcessBuilder("python3", "-I", "-B", workerScript);
            builder.environment().keySet().retainAll(java.util.Arrays.asList("PATH", "LANG", "CREDENTIALS_DIRECTORY",
                    "QWEN_TTS_API_KEY", "QWEN_TTS_ENDPOINT", "QWEN_TTS_WORKSPACE_ID"));
            worker = builder.redirectOutput(output.toFile()).start();
            try (OutputStream stdin = worker.getOutputStream()) {
                stdin.write(JsonUtils.toJsonByte(payload));
            }
            if (!worker.waitFor(180, TimeUnit.SECONDS)) throw new IllegalStateException("千问配音超时");
            if (worker.exitValue() == 29) throw new IllegalStateException("千问配音请求过于频繁，请稍后重试");
            if (worker.exitValue() != 0 || Files.size(output) < 10 || Files.size(output) > 32L * 1024 * 1024) {
                throw new IllegalStateException("千问配音失败，请检查服务配置或稍后重试");
            }
            byte[] bytes = Files.readAllBytes(output);
            if (bytes[0] != 'I' || bytes[1] != 'D' || bytes[2] != '3') throw new IllegalStateException("千问配音格式异常");
            return bytes;
        } catch (IOException ex) {
            throw new IllegalStateException("千问配音进程不可用");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("千问配音被中断");
        } finally {
            if (worker != null && worker.isAlive()) worker.destroyForcibly();
            if (output != null) cn.hutool.core.io.FileUtil.del(output.toFile());
        }
    }
}
