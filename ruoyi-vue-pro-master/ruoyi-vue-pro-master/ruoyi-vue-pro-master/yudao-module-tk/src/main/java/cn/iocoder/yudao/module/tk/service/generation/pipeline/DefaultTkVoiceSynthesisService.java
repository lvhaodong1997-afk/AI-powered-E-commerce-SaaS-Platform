package cn.iocoder.yudao.module.tk.service.generation.pipeline;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.module.infra.api.file.FileApi;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkGenerationTaskDO;
import cn.iocoder.yudao.module.tk.service.voice.TkQwenVoices;
import org.springframework.stereotype.Service;

import javax.annotation.Resource;

@Service
public class DefaultTkVoiceSynthesisService implements TkVoiceSynthesisService {

    @Resource
    private FileApi fileApi;
    @Resource
    private TkVoiceProviderRouter voiceProviderRouter;

    @Override
    public TkAudioAsset synthesize(TkGenerationTaskDO task, String scriptText) {
        String directory = StrUtil.format("tk/{}/{}/generation-tasks/{}", task.getTenantId(), task.getCompanyId(), task.getId());
        String provider = TkTtsProviderEnum.normalize(task.getTtsProvider());
        // Retries keep their original record, but must not send a new paid request to MiniMax.
        boolean legacy = TkTtsProviderEnum.MINIMAX.equals(provider);
        TkVoiceTtsClient client = voiceProviderRouter.resolve(legacy ? TkTtsProviderEnum.QWEN : provider);
        String format = StrUtil.blankToDefault(client.audioFormat(), "mp3");
        byte[] audioBytes = client.synthesize(TkVoiceSynthesisRequest.builder()
                .text(scriptText)
                .voiceCode(legacy ? TkQwenVoices.DEFAULT : task.getVoiceCode())
                .targetLanguage(task.getTargetLanguage())
                .mimoVoiceMode(task.getMimoVoiceMode())
                .mimoVoiceCode(task.getMimoVoiceCode())
                .mimoVoicePrompt(task.getMimoVoicePrompt())
                .mimoVoiceSampleUrl(task.getMimoVoiceSampleUrl())
                .finalSynthesis(true)
                .build());
        String audioUrl = fileApi.createFile(audioBytes,
                StrUtil.format("voice-{}.{}", task.getId(), format), directory,
                "mp3".equalsIgnoreCase(format) ? "audio/mpeg" : "audio/" + format);
        return new TkAudioAsset(audioUrl, null);
    }

}
