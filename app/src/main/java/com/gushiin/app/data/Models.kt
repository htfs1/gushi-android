package com.gushiin.app.data

/** 帖子列表里的一项 */
data class TopicSummary(
    val id: Long,
    val title: String,
    val author: String,
    val authorId: Long?,
    val avatar: String?,
    val forum: String?,
    val forumId: Long?,
    val replyCount: Int?,
    val lastReplyUser: String?,
    val timeText: String?,
    val activityAt: Long?,
    val pinned: Boolean,
    /** 2.2.1：网页列表上标了「• 未读」（有没看过的回复） */
    val unread: Boolean = false,
    val badges: List<String>,
    /** 2.2.2：网页列表上那个时间的时间戳（秒），App 按它重新算「7分钟前」这类文字 */
    val timeAt: Long? = null,
    /** 2.2.2：这个时间是发帖时间（「新帖子」列表，排在作者后面）；false 是最后回复时间（排在最后回复人后面） */
    val timeIsPost: Boolean = false,
    /** 2.2.3：标题后面网页标的标记（精华、热、需 TL1 查看、红包结束……），带种类好照网页配色 */
    val marks: List<TopicMark> = emptyList(),
)

/**
 * 2.2.3：帖子标题旁的标记。kind 照网页的 class：
 * digest 精华（topic-management-badge-digest）/ hot 热 / manage 其他管理标记 / gate 查看等级（user_level-topic-gate-badge）/
 * gift 红包进行中（point-gift-topic-badge）/ giftEnd 红包结束（point-gift-topic-badge-end）/ other
 */
/** 2.2.3：下载资源的「积分购买」/「口令解锁」表单（.download-unlock-form），提交照网页 fetch(POST, FormData) */
data class TopicMark(val text: String, val kind: String, val title: String? = null)

data class ListPage(
    val items: List<TopicSummary>,
    val page: Int,
    val hasNext: Boolean,
    val lastPage: Int?,
)

/** 正文里的一段内容 */
sealed class Block {
    data class Para(val spans: List<Span>) : Block()
    data class Heading(val level: Int, val spans: List<Span>) : Block()
    data class Image(val url: String, val link: String?, val alt: String?) : Block()
    data class Code(val text: String) : Block()
    data class Quote(val blocks: List<Block>) : Block()
    data class ListItem(val marker: String, val depth: Int, val blocks: List<Block>) : Block()
    data class Table(val rows: List<List<String>>) : Block()
    object Rule : Block()
    /**
     * 2.1.19：网站的「隐藏内容」（e_hide 插件，[hide] 块）。付积分才能看：
     * 没解锁时 form 是网站给的「支付 N 积分查看」表单；已解锁时 content 是里面的正文。
     */
    data class Hide(
        val title: String,
        val price: Int?,            // 需要多少积分（「需 66 积分」）
        val unlocked: Boolean,
        val tip: String?,           // 网站写的说明（「登录并支付 66 积分即可查看。」）
        val note: String?,          // 表单旁的提示（比如积分不足）
        val form: HideForm?,        // 已登录、未解锁时的支付表单
        val loginUrl: String?,      // 没登录时的「登录查看」
        val content: List<Block>,   // 已解锁时的正文
    ) : Block()

    /**
     * 2.1.20：红包卡片（网站 point_gift 插件的 span.pg-card）。
     * state：open 可拆 / claimed 已领过 / mine 自己发的 / done 领完 / expired 过期 / dead 已失效（照 data-pg-state）。
     */
    /** 2.2：发帖插入的股票行情（span.qe-card），code 是网站写的代码，可能带 sh/sz 前缀；day=日线，否则分时 */
    data class StockEmbed(val code: String, val day: Boolean) : Block()

    /**
     * 2.2.3：附件 / 下载资源。两种来源：
     * - 正文里的附件链接 <a href="/attachment?f=…&name=文件名">（plain = true，免费直接下）
     * - 网站 download_assets 插件的 section.download-resource（主楼下面的「下载资源」框）：
     *   locked = 有 download-resource-locked（没登录、要回帖、要积分、要口令）；解锁了会给「立即下载」链接。
     * 网页上不显示文件大小和下载次数；大小是 App 点开前用 HEAD 问网站要的（Content-Length）。
     */
    data class Attachment(
        val title: String,
        val url: String?,           // 能直接下载的地址（/attachment?…）；还没解锁时为 null
        val fileName: String?,      // 链接 name= 参数里的文件名
        val plain: Boolean,
        val locked: Boolean = false,
        val count: String? = null,       // 页面上写了下载次数时才有
        val size: String? = null,        // 页面上写了大小时才有
    ) : Block()
    data class RedPacket(
        val id: String,
        val state: String,
        val title: String,           // 「xinye 的红包」
        val sub: String,             // 「红包已被领完」「点击拆开」等网站原话
        val total: String,           // 总积分
        val status: String,          // 「20/20 已领取 · 剩余 0」
        val gotAmount: String?,      // 已领过时「恭喜你拆到 N 积分」里的 N
        val needPass: Boolean,
        val replyOnly: Boolean,
        val claimUrl: String,
        val walletUrl: String,
    ) : Block()
}

/** 隐藏内容的支付表单：照网页原样提交（地址、方法、编码和全部字段都来自网站的 <form>） */
data class HideForm(
    val action: String,
    val method: String,
    val multipart: Boolean,
    val fields: List<Pair<String, String>>,
    val button: String,
    val disabled: Boolean,
)

/** 行内文字片段 */
data class Span(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val strike: Boolean = false,
    val code: Boolean = false,
    val link: String? = null,
    /** 2.1.22：网站表情（img[src*=dream_emoji/]）的图片地址：跟文字排在同一行的小图，text 是「[名称]」 */
    val emoji: String? = null,
)

data class LikeInfo(
    val formAction: String,
    val fields: List<Pair<String, String>>,
    val liked: Boolean,
    val count: Int?,
    val self: Boolean,
    val requireCoin: Boolean,
    /** 2.1.22：打赏 / 投币选项（data-like-coin-options），主楼是 topic（「点赞打赏」框），回帖是「点赞投币」框 */
    val options: List<Int> = emptyList(),
    val isTopic: Boolean = false,
    val title: String? = null,
    val tipCount: Int? = null,
    val tipTotal: Int? = null,
    val myPoints: Int? = null,
    /** 已经投过币：点赞不能取消 */
    val coined: Boolean = false,
    /** 点赞积分：页面上有「点赞后可见」提示（[data-like-coin-gate-notice]），给主楼点赞后要重新加载 */
    val gate: Boolean = false,
)

data class Post(
    val domId: String,
    val floor: Int?,          // 主楼为 null
    val author: String,
    val authorId: Long?,
    val avatar: String?,
    val isOp: Boolean,
    val level: String?,
    val time: String?,
    val replyTo: String?,     // 例如“回复 #8”
    val depth: Int,
    val blocks: List<Block>,
    val like: LikeInfo?,
    /** 网站楼层上的「回复」（.quote-reply）带的 data-username；没有这个按钮（没登录、被锁帖）时为 null */
    val replyUser: String? = null,
    /** 同一个按钮带的 data-floor，主楼没有 */
    val replyFloor: Int? = null,
    /** 帖子本身那一楼（id 为 post-<帖子id>），只显示在最上面一次 */
    val isMain: Boolean = false,
    /** 楼层在、但没有作者也没有正文时，网站在这一楼里写的字（没有字时是一句说明），不画成空卡片 */
    val notice: String? = null,
    /** 2.1.22：网页给这一楼的编辑入口（a.icon-edit 的 /topic_edit/ID 或 /reply_edit/ID）；没有就不显示编辑按钮 */
    val editUrl: String? = null,
    /** 2.1.22：楼层头上的「领到 N 积分」（.point-gift-claim-mark） */
    val giftMark: String? = null,
    /** 点赞积分：楼层头上的「+20」（reply_recommend 红包奖励）和它的提示原话 */
    val reward: String? = null,
    val rewardTip: String? = null,
)

data class FormSpec(
    val action: String,
    val method: String,
    val fields: List<FormField>,
    /** 表单要过人机验证时的参数（网站在表单里放了 <template data-user-review-form-captcha>） */
    val cap: CapSpec? = null,
    /** 提交按钮自己的 name/value（网站脚本提交时会带上） */
    val submitter: Pair<String, String>? = null,
    /** 编辑器的上传配置（图片走 data-nb-editor-cloud-url / tg-url，附件走 .attachment-uploader[data-upload-url]） */
    val upload: UploadSpec? = null,
    /** 提交按钮上的字（「立即兑换」「确认转赠」），没有就是 null */
    val submitLabel: String? = null,
    /** 2.1.20：发帖页「发红包」面板（[data-point-gift-compose]）上的余额、手续费比例、开关字段名 */
    val packet: PacketCompose? = null,
)

data class PacketCompose(val balance: Int?, val rate: Int, val toggleName: String?, val note: String?)

data class UploadSpec(
    val imageUrl: String?,
    val attachmentUrl: String?,
    val attachmentMaxMb: Int,
    val attachmentAccept: String?,
    /** 服务端渲染预览：POST body + topic_id + _csrf → {ok, html} */
    val previewUrl: String? = null,
    val topicId: String = "0",
)

data class FormField(
    val name: String,
    val kind: String,          // text / hidden / textarea / select / checkbox / radio / file / ...
    val value: String,
    val checked: Boolean = true,
    val label: String? = null,
    val options: List<Pair<String, String>> = emptyList(), // value to text
    /** 字段所在的分组（页签 / fieldset / 小标题），发帖页的「下载资源」「点赞设置」「添加投票」「等级权限」靠它分区 */
    val group: String? = null,
    val placeholder: String? = null,
    val hint: String? = null,
    val min: String? = null,
    val max: String? = null,
    val required: Boolean = false,
)

/** 帖子正文下的「移动版块」（[data-topic-move]），只有有权限的人看得到 */
data class TopicMove(
    val endpoint: String,
    val csrf: String,
    val topicId: String,
    /** data-allowed="0" 时点选项只提示 [hint]，不提交 */
    val allowed: Boolean,
    val hint: String,
    val options: List<TopicMoveOption>,
)

data class TopicMoveOption(val forumId: Int, val name: String)

data class TopicPage(
    val id: Long,
    val title: String,
    val forum: String?,
    val forumId: Long?,
    val views: String?,
    val replies: String?,
    val posts: List<Post>,
    val page: Int,
    val hasNext: Boolean,
    val lastPage: Int?,
    val replyForm: FormSpec?,
    val loginRequiredToReply: Boolean,
    /** 网站的「以下为新回复」分隔条（li.post-item.unread-split）后面第一层楼的 id；没有分隔条时为 null */
    val unreadFrom: String? = null,
    /** 分隔条上的字，网站写的是「以下为新回复」 */
    val unreadLabel: String? = null,
    /** 楼层列表里没认出来、没显示的节点（写进诊断日志） */
    val skipped: List<String> = emptyList(),
    /** 「移动版块」；没有权限或页面上没有时为 null */
    val move: TopicMove? = null,
    /** 2.1.20：页面底部红包弹层（#pg-overlay）上的 _csrf 和领取明细地址 */
    val packetCsrf: String? = null,
    val packetClaimsUrl: String? = null,
    /** 2.2.3：标题旁的标记（精华、需 TL1 查看、红包……） */
    val marks: List<TopicMark> = emptyList(),
    /** 积分下载（topic/2232）：主楼下面的「下载资源」框 */
    val downloads: List<PointsDownload.Box> = emptyList(),
    /** 侧栏用户卡片上的「积分 N」（打开页面时的余额） */
    val myPoints: Int? = null,
)

data class Forum(val id: Long, val name: String, val count: String?)

data class CurrentUser(val id: Long, val name: String, val unread: Int)

data class Notice(val text: String, val link: String?, val time: String?, val unread: Boolean, val avatar: String? = null, val actor: String? = null)

data class IndexQuote(val name: String, val flag: String, val pct: String, val up: Boolean?)

data class Flash(val day: String?, val time: String, val title: String, val text: String, val important: Boolean)

data class UserProfile(val id: Long, val name: String, val avatar: String?, val info: List<String>)

/** 「我的」页快捷功能、频道入口等站内页面的原生展示：标题、页签、正文块、原生表单、帖子列表 */
data class SitePage(
    val title: String,
    val url: String,
    val tabs: List<SiteTab>,
    val blocks: List<Block>,
    val forms: List<FormSpec>,
    val topics: List<TopicSummary>,
    val hasNext: Boolean,
    val page: Int,
)

data class SiteTab(val label: String, val path: String, val active: Boolean)
