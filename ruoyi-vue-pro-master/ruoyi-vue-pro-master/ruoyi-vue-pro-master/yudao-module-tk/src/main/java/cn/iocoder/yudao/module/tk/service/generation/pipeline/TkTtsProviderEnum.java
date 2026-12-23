package cn.iocoder.yudao.module.tk.service.generation.pipeline;

import cn.hutool.core.util.StrUtil;

public final class TkTtsProviderEnum {

    public static final String DASHSCOPE = "DASHSCOPE";
    public static final String MIMO = "MIMO";
    public static final String MINIMAX = "MINIMAX";
    public static final String QWEN = "QWEN";

    private TkTtsProviderEnum() {
    }

    public static String normalize(String provider) {
        String value = StrUtil.blankToDefault(provider, DASHSCOPE).trim().toUpperCase(java.util.Locale.ROOT);
        if (!StrUtil.equalsAny(value, DASHSCOPE, MIMO, MINIMAX, QWEN)) {
            throw new IllegalStateException("Unsupported voice provider: " + value);
        }
        return value;
    }

    public static String forNewTask(String provider) {
        String value = normalize(StrUtil.blankToDefault(provider, QWEN));
        return MINIMAX.equals(value) ? QWEN : value;
    }
}
