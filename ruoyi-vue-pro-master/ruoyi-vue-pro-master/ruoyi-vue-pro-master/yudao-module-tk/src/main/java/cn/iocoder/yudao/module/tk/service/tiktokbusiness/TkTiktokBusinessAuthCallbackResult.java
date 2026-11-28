package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor(staticName = "of")
public class TkTiktokBusinessAuthCallbackResult {

    private boolean success;
    private String message;
}
