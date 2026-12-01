package cn.iocoder.yudao.module.tk.dal.dataobject;

import cn.iocoder.yudao.framework.tenant.core.db.TenantBaseDO;
import com.baomidou.mybatisplus.annotation.KeySequence;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.*;

import java.time.LocalDateTime;

@TableName("tk_tiktok_business_publish")
@KeySequence("tk_tiktok_business_publish_seq")
@Data
@EqualsAndHashCode(callSuper = true)
@ToString(callSuper = true)
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class TkTiktokBusinessPublishDO extends TenantBaseDO {

    @TableId
    private Long id;
    private Long companyId;
    private Long businessAccountId;
    private String openId;
    private String mediaType;
    private Boolean draftFlag;
    private String caption;
    private String mediaUrls;
    private String shareId;
    private String officialStatus;
    private String officialMessage;
    private String officialPayload;
    private String failReason;
    private LocalDateTime lastPollTime;
}
