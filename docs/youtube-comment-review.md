# ClipForge Studio：YouTube 评论权限录屏

## 录制准备

- 核对 Google Auth Platform 项目与实际 OAuth 客户端一致。此处演示的是「YouTube 发布」，不是第三方工作区的只读接口。使用有发布、查询和授权权限的测试用户及自有测试频道。请勿使用客户数据。
- 使用可评论的测试视频。可选择「不公开」并在 YouTube 确认实际可见性和评论设置；私密视频不适合演示评论。受众和合成内容按实际选择。提前用获准参与的另一测试频道留一条普通评论、一条待审核评论，演示前确认确实能看到。
- 录制前切换 Google 账号语言为 English。使用专用测试账号；从登录后的产品首页开始，保留地址栏、应用名称、授权域名和客户端 ID。不要拍摄密码、验证码、密钥、授权码或令牌。不要展示模拟结果。产品界面是中文时，加英文旁白或字幕。

## 建议镜头

| 步骤 | 实际操作与画面 | 英文旁白 |
| --- | --- | --- |
| 1 | 打开产品首页和 Privacy Policy 的 Google and YouTube Data，进入「YouTube 发布」。 | ClipForge Studio lets creators publish videos and optionally manage comments on their own uploads. |
| 2 | 点「绑定频道」，展示完整 Google 授权流程，返回后展示所选频道。 | We use youtube.readonly to identify the selected channel and check video processing. |
| 3 | 选择自有测试视频，填写标题、可见性和声明；确认发布，展示成功记录及 YouTube 视频。 | We use youtube.upload to upload the video with the settings chosen by the creator. |
| 4 | 对尚未升级的频道，从「发布记录 → 评论管理 → 使用 Google 补充授权」进入。完整展示 Google 同意页、权限和确认，选择**同一频道**，回到原作品。 | Basic publishing works without comment management. When I choose to manage comments, the app requests youtube.force-ssl for this channel. |
| 5 | 展示原评论、搜索、回复；仅对自有测试留言发表、编辑、删除并展示二次确认。回到 YouTube 刷新，核对实际结果。 | Read-only and upload access cannot post replies or modify comments. Only actions I request are sent to YouTube. |
| 6 | 在「待审核」核对测试留言，再演示通过或拒绝；拒绝会隐藏该评论和相关回复。打开「操作记录」，展示日期、动作、结果。 | I can moderate comments on my videos. The activity history records the action and outcome, not comment text. |
| 7 | 说明可在产品解绑；需要撤销 Google 授权时，在 Google 账号第三方连接中移除应用。 | Disconnecting disables the local connection. I can also revoke access in my Google Account. |

仅对测试数据进行真实操作。若出现权限未授予、结果待核实或平台不返回待审核回复，先到 YouTube Studio 核实，不要重复发送，不把失败录成成功。若授权页被跳过，先用专用测试账号在 Google 端撤销旧授权再重录，不要撤销生产用户授权。录制后将视频设为不公开，使用未登录窗口确认链接可观看；以验证中心的具体要求为准。若同一项目还申请了其他范围，需单独展示对应真实功能，本流程不演示分析报表。

## 权限用途英文草稿

ClipForge Studio uses youtube.readonly to identify the channel selected by the user and check video processing status. It uses youtube.upload to upload videos with the title, description and visibility chosen by the creator. When the creator chooses Manage Comments on a published video, we request youtube.force-ssl to read comments and replies, post comments and replies, edit or delete the channel's own comments, and approve or reject comments on that video. Neither youtube.readonly nor youtube.upload permits these comment writes and moderation actions. Basic publishing is available without opting into comment management. We do not use this feature to delete videos or modify ratings or captions.

参考：[OAuth 验证准备](https://support.google.com/cloud/answer/13463073?hl=en)、[审核演示要求](https://support.google.com/cloud/answer/16899855?hl=en)、[评论串](https://developers.google.com/youtube/v3/docs/commentThreads/list)、[审核操作](https://developers.google.com/youtube/v3/docs/comments/setModerationStatus)。
