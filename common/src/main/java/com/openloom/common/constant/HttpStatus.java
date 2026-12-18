package com.openloom.common.constant;

public class HttpStatus {
    /**
     * 继续
     */
    public static final int CONTINUE = 100;
    /**
     * 切换协议。服务器根据客户端的请求切换协议。只能切换到更高级的协议，例如，切换到HTTP的新版本协议
     */
    public static final int SWITCHING_PROTOCOLS = 101;
    /**
     * 此代码表示服务器已收到并正在处理该请求，但当前没有响应可用。
     */
    public static final int PROCESSING = 102;
    /**
     * 此状态代码主要用于与 Link 链接头一起使用，以允许用户代理在服务器准备响应阶段时开始预加载 preloading 资源。
     */
    public static final int EARLY_HINTS = 103;
    /**
     * 操作成功
     */
    public static final int SUCCESS = 200;
    /**
     * 对象创建成功
     */
    public static final int CREATED = 201;
    /**
     * 请求已经被接受
     */
    public static final int ACCEPTED = 202;
    /**
     * 非授权信息。请求成功。但返回的meta信息不在原始的服务器，而是一个副本
     */
    public static final int NON_AUTHORITATIVE_INFORMATION = 203;
    /**
     * 操作已经执行成功，但是没有返回数据
     */
    public static final int NO_CONTENT = 204;
    /**
     * 重置内容。服务器处理成功，用户终端（例如：浏览器）应重置文档视图。可通过此返回码清除浏览器的表单域
     */
    public static final int RESET_CONTENT = 205;
    /**
     * 部分内容。服务器成功处理了部分GET请求
     */
    public static final int PARTIAL_CONTENT = 206;
    /**
     * 对于多个状态代码都可能合适的情况，传输有关多个资源的信息。
     */
    public static final int MULTI_STATUS = 207;
    /**
     * 在 DAV 里面使用 <dav:propstat> 响应元素以避免重复枚举多个绑定的内部成员到同一个集合。
     */
    public static final int ALREADY_REPORTED = 208;
    /**
     * 服务器已经完成了对资源的GET请求，并且响应是对当前实例应用的一个或多个实例操作结果的表示。
     */
    public static final int IM_USED = 226;
    /**
     * 请求拥有多个可能的响应。用户代理或者用户应当从中选择一个。（没有标准化的方法来选择其中一个响应，但是建议使用指向可能性的 HTML 链接，以便用户可以选择。）
     */
    public static final int MULTI_CHOICES = 300;
    /**
     * 请求资源的 URL 已永久更改。在响应中给出了新的 URL。
     */
    public static final int MOVED_PERM = 301;
    /**
     * 此响应代码表示所请求资源的 URI 已 暂时 更改。未来可能会对 URI 进行进一步的改变。因此，客户机应该在将来的请求中使用这个相同的 URI。
     */
    public static final int FOUND = 302;
    /**
     * 服务器发送此响应，以指示客户端通过一个 GET 请求在另一个 URI 中获取所请求的资源。
     */
    public static final int SEE_OTHER = 303;

    /**
     * 资源没有被修改
     */
    public static final int NOT_MODIFIED = 304;
    /**
     * 在 HTTP 规范中定义，以指示请求的响应必须被代理访问。由于对代理的带内配置的安全考虑，它已被弃用。
     */
    public static final int USE_PROXY = 305;
    /**
     * 此响应代码不再使用；它只是保留。它曾在 HTTP/1.1 规范的早期版本中使用过。
     */
    public static final int UNUSED = 306;
    /**
     * 服务器发送此响应，以指示客户端使用在前一个请求中使用的相同方法在另一个 URI 上获取所请求的资源。这与 302 Found HTTP 响应代码具有相同的语义
     * 但用户代理 不能 更改所使用的 HTTP 方法：如果在第一个请求中使用了 POST，则在第二个请求中必须使用 POST
     */
    public static final int TEMPORARY_REDIRECT = 307;
    /**
     * 这意味着资源现在永久位于由Location: HTTP Response 标头指定的另一个 URI。这与 301 Moved Permanently HTTP 响应代码具有相同的语义
     * 但用户代理不能更改所使用的 HTTP 方法：如果在第一个请求中使用 POST，则必须在第二个请求中使用 POST。
     */
    public static final int PERMANENT_REDIRECT = 308;
    /**
     * 参数列表错误（缺少，格式不匹配）
     */
    public static final int BAD_REQUEST = 400;
    /**
     * 未授权
     */
    public static final int UNAUTHORIZED = 401;
    /**
     * 此响应代码保留供将来使用。创建此代码的最初目的是将其用于数字支付系统，但是此状态代码很少使用，并且不存在标准约定。
     */
    public static final int PAYMENT_REQUIRED = 402;
    /**
     * 客户端没有访问内容的权限；也就是说，它是未经授权的，因此服务器拒绝提供请求的资源。与 401 Unauthorized 不同，服务器知道客户端的身份。
     */
    public static final int FORBIDDEN = 403;
    /**
     * 资源，服务未找到
     */
    public static final int NOT_FOUND = 404;
    /**
     * 不允许的http方法
     */
    public static final int BAD_METHOD = 405;
    /**
     * 当 web 服务器在执行服务端驱动型内容协商机制后，没有发现任何符合用户代理给定标准的内容时，就会发送此响应。
     */
    public static final int NOT_ACCEPTABLE = 406;
    /**
     * 类似于 401 Unauthorized 但是认证需要由代理完成。
     */
    public static final int PROXY_AUTHENTICATION_REQUIRED = 407;
    /**
     * 此响应由一些服务器在空闲连接上发送，即使客户端之前没有任何请求。这意味着服务器想关闭这个未使用的连接。由于一些浏览器
     * 如 Chrome、Firefox 27+ 或 IE9，使用 HTTP 预连接机制来加速冲浪，所以这种响应被使用得更多。还要注意的是，有些服务器只是关闭了连接而没有发送此消息。
     */
    public static final int REQUEST_TIMEOUT = 408;
    /**
     * 当请求与服务器的当前状态冲突时，将发送此响应。
     */
    public static final int CONFLICT = 409;
    /**
     * 当请求的内容已从服务器中永久删除且没有转发地址时，将发送此响应。客户端需要删除缓存和指向资源的链接。
     * HTTP 规范打算将此状态代码用于“有限时间的促销服务”。API 不应被迫指出已使用此状态代码删除的资源。
     */
    public static final int GONE = 410;
    /**
     * 服务端拒绝该请求因为 Content-Length 头部字段未定义但是服务端需要它。
     */
    public static final int LENGTH_REQUIRED = 411;
    /**
     * 客户端在其头文件中指出了服务器不满足的先决条件。
     */
    public static final int PRECONDITION_FAILED = 412;
    /**
     * 请求实体大于服务器定义的限制。服务器可能会关闭连接，或在标头字段后返回重试 Retry-After。
     */
    public static final int PAYLOAD_TOO_LARGE = 413;
    /**
     * 客户端请求的 URI 比服务器愿意接收的长度长。
     */
    public static final int URI_TOO_LONG = 414;
    /**
     * 服务器不支持请求数据的媒体格式，因此服务器拒绝请求。
     */
    public static final int UNSUPPORTED_TYPE = 415;
    /**
     * 无法满足请求中 Range 标头字段指定的范围。该范围可能超出了目标 URI 数据的大小。
     */
    public static final int RANGE_NOT_SATISFIABLE = 416;
    /**
     * 此响应代码表示服务器无法满足 Expect 请求标头字段所指示的期望。
     */
    public static final int EXPECTATION_FAILED = 417;
    /**
     * 服务端拒绝用茶壶煮咖啡。笑话，典故来源茶壶冲泡咖啡
     */
    public static final int IM_A_TEAPOT = 418;
    /**
     * 请求被定向到无法生成响应的服务器。这可以由未配置为针对请求 URI 中包含的方案和权限组合生成响应的服务器发送。
     */
    public static final int MISDIRECTED_REQUEST = 421;
    /**
     * 请求格式正确，但由于语义错误而无法遵循。
     */
    public static final int UNPROCESSABLE_ENTITY = 422;
    /**
     * 正在访问的资源已锁定。
     */
    public static final int LOCKED = 423;
    /**
     * 由于前一个请求失败，请求失败。
     */
    public static final int FAILED_DEPENDENCY = 424;
    /**
     * 表示服务器不愿意冒险处理可能被重播的请求。
     */
    public static final int TOO_EARLY = 425;
    /**
     * 服务器拒绝使用当前协议执行请求，但在客户端升级到其他协议后可能愿意这样做。 服务端发送带有Upgrade 字段的 426 响应 来表明它所需的协议（们）。
     */
    public static final int UPGRADE_REQUIRED = 426;
    /**
     * 源服务器要求请求是有条件的。此响应旨在防止'丢失更新'问题，即当第三方修改服务器上的状态时，客户端 GET 获取资源的状态，对其进行修改并将其 PUT 放回服务器，从而导致冲突。
     */
    public static final int PRECONDITION_REQUIRED = 428;
    /**
     * 用户在给定的时间内发送了太多请求（"限制请求速率"）
     */
    public static final int TOO_MANY_REQUESTS = 429;
    /**
     * 服务器不愿意处理请求，因为其头字段太大。在减小请求头字段的大小后，可以重新提交请求。
     */
    public static final int REQUEST_HEADER_FIELDS_TOO_LARGE = 431;
    /**
     * 用户代理请求了无法合法提供的资源，例如政府审查的网页。
     */
    public static final int UNAVAILABLE_FOR_LEGAL_REASONS = 451;
    /**
     * 服务器遇到了不知道如何处理的情况。
     */
    public static final int ERROR = 500;
    /**
     * 服务器不支持请求方法，因此无法处理。服务器需要支持的唯二方法（因此不能返回此代码）是 GET and HEAD.
     */
    public static final int NOT_IMPLEMENTED = 501;
    /**
     * 此错误响应表明服务器作为网关需要得到一个处理这个请求的响应，但是得到一个错误的响应。
     */
    public static final int BAD_GATEWAY = 502;
    /**
     * 服务器没有准备好处理请求。常见原因是服务器因维护或重载而停机。请注意，与此响应一起，应发送解释问题的用户友好页面。
     * 这个响应应该用于临时条件和如果可能的话，HTTP 标头 Retry-After 字段应该包含恢复服务之前的估计时间。
     * 网站管理员还必须注意与此响应一起发送的与缓存相关的标头，因为这些临时条件响应通常不应被缓存。
     */
    public static final int SERVICE_UNAVAILABLE = 503;
    /**
     * 当服务器充当网关且无法及时获得响应时，会给出此错误响应。
     */
    public static final int GATEWAY_TIMEOUT = 504;
    /**
     * HTTP版本不受支持
     */
    public static final int HTTP_VERSION_NOT_SUPPORTED = 505;
    /**
     * 服务器存在内部配置错误：所选的变体资源被配置为参与透明内容协商本身，因此不是协商过程中的适当终点。
     */
    public static final int VARIANT_ALSO_NEGOTIATES = 506;
    /**
     * 无法在资源上执行该方法，因为服务器无法存储成功完成请求所需的表示。
     */
    public static final int INSUFFICIENT_STORAGE = 507;
    /**
     * 服务器在处理请求时检测到无限循环。
     */
    public static final int LOOP_DETECTED = 508;
    /**
     * 服务器需要对请求进行进一步扩展才能完成请求。
     */
    public static final int NOT_EXTENDED = 510;
    /**
     * 指示客户端需要进行身份验证才能获得网络访问权限。
     */
    public static final int NETWORK_AUTHENTICATION_REQUIRED = 511;
    // 以下为自定义状态码
    /**
     * 前端需要更新
     */
    public static final int NEED_UPDATE = 600;
    /**
     * 需要验证码
     */
    public static final int NEED_CAPTURE = 601;
    /**
     * 验证码校验失败（前端滑块组件自行展示失败提示，不走全局弹错）
     */
    public static final int CAPTCHA_FAIL = 602;
    /**
     * 超管绑定登录令牌（TOTP）后，密码校验通过还需输入验证器动态码
     */
    public static final int NEED_TOTP = 603;
    /**
     * 登录令牌动态码校验失败（登录页动态码输入框自行展示失败提示，不走全局弹错）
     */
    public static final int TOTP_FAIL = 604;
    /**
     * adSSO 免密登录待验证凭证不存在或已过期（登录页自行关框提示，不走全局弹错）
     */
    public static final int ADSSO_TOTP_TOKEN_INVALID = 605;
    /**
     * 当前密码为管理员设置的初始/重置密码或系统默认密码，需要先修改密码（前端弹不可关闭改密框，不走全局弹错）
     */
    public static final int NEED_CHANGE_PWD = 606;
    /**
     * 分享已关闭（动态页面未开启分享，分享壳展示专用占位，不走全局弹错）
     */
    public static final int SHARE_CLOSED = 607;
}
