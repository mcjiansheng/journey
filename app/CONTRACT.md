# 实现合同

权威：../docs/设计文档/01、02、03、05（含 C23）。代码目录 app，与历史原型隔离。Node >=22.13，ES modules，node:sqlite 持久化 WAL；React/Vite。所有 API 相对 BASE_PATH（默认 /）；客户端 api helper 自动加前缀。无示例业务数据、无生产认证绕过。

## 数据与 API

JSON 请求/响应；错误 {error:{code,message,details?}}。Cookie HttpOnly 会话，变更检查 Origin + CSRF（GET /api/session 返回 csrfToken）。

- GET /api/config -> {basePath,amapKey,staticMap:boolean,auth:{email:boolean,phone:boolean},version}（`staticMap` 表示服务端配置了高德「Web 服务」key `AMAP_WEB_KEY`，可用 `/_AMapService/v3/staticmap`；否则白板地图小组件直接拼接高德栅格瓦片）
- POST /api/auth/register {identifier,password,displayName}、POST /api/auth/login {identifier,password} -> session；本轮正式 UI 使用密码账号。
- 可选验证码渠道：POST /api/auth/request {identifier} -> {challengeId,expiresIn}，POST /api/auth/verify {challengeId,code,displayName?} -> session。
- GET /api/session -> {user:{id,displayName,identifier,isAdmin,preferences},csrfToken,serverTime}，未登录返回 401。
- POST /api/auth/logout；PATCH /api/me {displayName?,preferences?} -> user。
- POST /api/clock {deviceId} -> {leaseId,serverTime,expiresAt}，租约绑定用户。操作 clock={leaseId,elapsedMs,uncertaintyMs,uncertain?}；发生时刻=serverTime+elapsedMs，不用到达顺序。客户端以 performance.now 单调差计算，侦测墙钟突变；已排队时钟不可改写。离线刷新后的新编辑若无法建立时间依据，保留队列，联网后允许用户明确重新应用。不同租约竞争时间区间无法判断且无因果依据时返回 CLOCK_UNCERTAIN，原值不变。精确同刻用 operationId 稳定定序。服务端拒绝未来、超租期及不合法证据。
- GET /api/trips -> {trips:[Trip],navigation:{lastTripId?,contexts?}}
- POST /api/trips {id,name,teamMode:'admin'|'equal',timezone,currency,dayCount,startDate,destination} -> Snapshot。新建要求目的地 trim 后非空、合法非空 startDate、显式 dayCount（1–365，按含首尾日期的自然日计算），并显式选择团队模式。客户端根据真实目的地行政区划确定当地 IANA 时区并预填 timezone，用户可手动调整；未能解析时须手动选择；服务端核验提交时区。客户端将必填的起止日期转换为 startDate + dayCount，存储与 API 不新增 endDate。历史无日期旅程继续允许读取、编辑与既有改期操作。
- destination 是一段共享文本，可以写多个城市，如「南京、常州、上海」。客户端按 `、` `,` `，` `;` `；` `/` `|` 拆分，去掉空项和重复，保持书写顺序，最多识别 12 个；`·` 不拆分（常用来写「云南·大理」这类上下级）。规则在 app/src/destinations.js。旅程仍只有一个 timezone：各城市时区一致时取该时区，不一致或有城市未收录时取第一站的时区。地点搜索、地理编码与公交查询每次只向高德传一个城市，不传整段文本。
- GET /api/trips/:id -> Snapshot={trip:Trip,members:[Member],objects:[Object],cursor:number,epoch:number}。
- GET /api/trips/:id/members -> {members:[Member]}，供成员与邀请界面独立刷新；Snapshot 中继续保留成员摘要，支持顶部头像、权限判断与离线展示。
- Trip={id,name,ownerId,createdBy,teamMode,timezone,currency,destination,startDate:null|string,dayCount,state,generation,...}；Member={userId,displayName,isAdmin,canInvite,joinOrder}。
- Object={id,tripId,kind:'day'|'activity'|'favorite'|'expense'|'route'|'board'|'boardItem',payload,state:'active'|'deleted',generation,clocks?,expressions?}。expressions 数组 {userId,notParticipating,wishDelete,wishRestore}，只含当前成员。主快照排除 boardItem（仅返回 board）。
- board payload={title,order:number,background:'dots'|'grid'|'plain'}；boardItem payload={boardId,frame:{x,y,w,h,rotation,scale},z:number,content,style,linkedActivityId,createdBy}。content 按 type 区分（以 `server/model.mjs` 的 boardContent 为准）：note{text,html?}、text{text}、emoji{char}、image{assetId,mime,width,height,animated,caption}、gallery{images[{assetId,mime,width,height,animated,crop}]…}、todo{title,items[{id,text,done}]}、section{title}、link{url,title}、stroke{tool:'pen'|'highlighter',points}、shape{kind:'rect'|'ellipse'|'line'|'arrow',filled}、widget{kind,…}；widget.kind 为 activity{activityId} / day{dayId} / route{dayId} / place{favoriteId 或 place 二选一} / places{mark} / countdown / clock / expense，不得带其他目标字段；style 字段见 `src/board.js` 的 BOARD_STYLE_KEYS；frame、z、content、style、linkedActivityId 各为独立逻辑组。boardItem 删除与恢复不走表态，任何成员可直接执行，express 返回 VALIDATION。每旅程 active board ≤ 20，每 board active boardItem ≤ 2000，超限返回 BOARD_FULL (409)。
- GET /api/trips/:id/boards/:boardId/items?since=<cursor> -> {items:[{id,kind,payload,state,generation,clocks,changedCursor}],cursor,epoch} 白板增量拉取（无 since 全量含 deleted，按 changedCursor 升序；有 since 仅返回 changedCursor 大于 since 的项；对象不含 tripId 与 expressions）。POST /operations 操作 boardItem（objectType 为 boardItem 或目标对象是 boardItem）时省略 snapshot，仅返回 receipt={operationId,changed,ignored?,cursor,receivedAt,duplicate?}；changed=false 的回执不推进 cursor。新建旅程自动写入 id='default-board'（title='主白板'）；旧旅程在首次读取 items/presence 时惰性补齐同一 id，客户端可始终按 default-board 处理无自定义板的情况。epoch 与本地缓存的 epoch 不一致时客户端必须丢弃 cursor 全量重读（服务端每次进程启动分配更高 epoch）。
- 便签的 content.html 由服务端在创建和修改时按便签工具条的白名单清洗后保存（客户端渲染前仍应清洗）。笔迹的 content.points 是相对 frame 原点的坐标；缩放笔迹时客户端须把 frame 与 points 按同一比例一起提交。
- boardItem 的 delete / restore 由任何成员直接执行。请求携带的 generation 已过期时：对象若已处于目标状态（同伴先删除或先恢复了同一对象），返回 200 且 receipt.changed=false，不推进 cursor；否则仍返回 409 `STALE_GENERATION`。其他对象类型的 generation 校验不变。
- PUT /api/trips/:id/assets/:assetId?variant=full|thumb 二进制上传（静态图 ≤ 1.5MB，GIF ≤ 5MB，thumb ≤ 300KB，限流 60 次/分/用户）；GET 同路径返回不可变缓存资源。
- POST /api/trips/:id/boards/:boardId/presence {deviceId,selected,editing,live,leave?} -> 204（仅内存；限频 15次/秒/设备 且 60次/秒/用户；selected ≤ 20；live 最多 200 个对象，超限 422 VALIDATION；同一旅程 presence 条目上限 200，超限 429 RATE_LIMITED；15s 超时由服务端清理并广播 leave，不依赖是否有人订阅 SSE）；GET /api/trips/:id/events SSE 广播 event: presence/change。每用户每旅程最多 4 条 SSE 连接、服务全局 200 条，超限 429 RATE_LIMITED。presence 请求不占用全局 API 的 IP 限流配额。
- day payload={ordinal,date:null|string}；activity={title,dayId,order:number,time:{mode:'flexible'|'precise',period:'',start:null|'HH:mm',end:null|'HH:mm',endDayOffset:0},place:null|Place,buffers:{before:null|number,after:null|number},notes:'',url:''}。
- Place={name,address:'',lng:null|number,lat:null|number,provider:null|'amap',providerPlaceId:null|string,category:'',sourceUrl:'',fetchedAt:null|number,coordSystem:'GCJ-02'}，成组修改地点。
- favorite payload=Place；expense={title:'',payment:{status:'paid'|'estimated',amountMinor:null|integer,currency},notes:'',activityId:null|string}；route={fromId:null|string,fromPlace:null|Place,toId,mode:'walking'|'driving'|'bicycling'|'transit',minutes:null|number,manual:boolean,inputSignature:string,path:[],distance:null|number}。
- POST /api/trips/:id/operations Operation -> {snapshot,receipt}。Operation={id,objectId,kind:'create'|'patch'|'delete'|'restore'|'express'|'reschedule',objectType?,patch?,generation?,expression?,clock}。create 使用 patch 初始 payload；patch 只发送修改的顶层逻辑组（时间/payment/place 原子组），trip objectId=tripId 可 patch name/destination，模式修改走成员管理。express={notParticipating?:boolean,wishDelete?:boolean,wishRestore?:boolean}。create 相同高德 POI favorite 去重；已删除返回恢复路径错误。生命周期独立，旧轮命令拒绝，内容可更新隐藏对象。
- reschedule 操作 objectId=tripId，patch={startDate,dayCount,moves:[{activityId,dayId?,date?,ordinal?}]}；事务中建/复用计划日，保留未选活动原日期/时间；缩短范围不删对象。具体实现可补充合同，但先通知协调者。
- PATCH /api/trips/:id/members/:userId {isAdmin?,canInvite?}，DELETE 同 URL 移除，POST /api/trips/:id/leave {confirmPurge:boolean} -> {purged:boolean}；PATCH /api/trips/:id/team {teamMode}；POST /api/trips/:id/archive {archived:boolean} 是本人旅程列表整理。
- POST /api/trips/:id/invites {expiresInHours} -> {id,code,url,expiresAt}；GET 同 URL -> {invites:[{id,issuedBy,expiresAt,revokedAt}]}；DELETE /api/trips/:id/invites/:inviteId；GET /api/invites/:code 仅最小预览 {name,teamMode}；POST /api/invites/accept {code} -> Snapshot。
- GET /api/trips/:id/events 是 SSE（未登录 401，非成员或旅程不存在 / 已清除同读取快照 403 / 404 / 410）。事件：event:change / data:{cursor,epoch}，变更时客户端重读快照（epoch 高于本地快照、或 epoch 相同且 cursor 更大时才重读，与 sync.js 一致；两者与快照的 cursor / epoch 同源），连接建立立即发一次当前游标避免读取订阅间隙；event:presence（白板在线提示，见上；连接时补发 15 秒内的条目）；event:revoked / data:{}，成员被移出、旅程被清除、该会话登出或会话失效时发出并关闭连接。服务端每 15 秒复查会话与成员资格，有效时发注释行 `: heartbeat` 保活。连接数上限见上（每用户每旅程 4 条，超限 429）。
- PUT /api/navigation {lastTripId?,tripId?,context?} -> {ok:true}，context 账号隔离，包含 page/dayId/scroll/selection/draft/map。
- 地图安全代理 /_AMapService/*，服务端注入 jscode，限定高德域名与路径并鉴权限流。前端通过 SDK 插件搜索/逆编码/路线，不能输出安全密钥；/api/config 只暴露公开 JS key。

## 前端集成（实现于 src/sync.js）

export useJourney() hook -> {ready,user,config,trips,snapshot,context,status,error,pendingCount,pendingOperations,pendingRecoveryGroups,recoveryBusy,tripsLoadState,sessionExpired,api,login,logout,openTrip,goHome,refresh,createTrip,joinTrip,mutate,captureScope,setContext,setDraft,updateDrafts,persistLocal,clearError,retry,retryPending,reapplyPending,discardPending,updateProfile,refreshTrips}。
api(path,{method,body}) 返回解析 JSON；path=/api/... 自动加 base；throws Error 带 code/status/details。
login({identifier,password,displayName?,register:boolean})；openTrip(id)；createTrip(form)；joinTrip(code)。mutate({objectId,kind,objectType,patch,generation,expression}) 立即乐观更新并等待本机持久化，自动上传，返回 Promise；不会为权限管理建立离线队列。
setContext(patch)（同步更新 React、异步持久化/上传）、setDraft(key,value) context.drafts；goHome 保留本旅程 context 和成员身份。context 默认 {page:'itinerary',dayId:null,drafts:{},map:{},scroll:{}}。status='checking'|'syncing'|'synced'|'offline'|'blocked'|'error'，连接状态由权威读取与同步结果确认，不能只依据 navigator.onLine 或队列为空。tripsLoadState={status:'idle'|'loading'|'ready'|'error',error,hasLoaded}，首页区分加载失败、缓存列表与确认空列表。hook 单例控制器，多组件共用。

- captureScope() 返回账号、旅程与会话代次；mutate(input,scope) 在实际入队前核验作用域，setContext(patch,scope)、updateDrafts(updater,scope)、persistLocal(scope) 可供编辑器清理所属旅程的已保存输入，避免旧异步结果影响后来打开的旅程。
- 每段旅程按原队列顺序上传，阻塞项之后的修改暂停，其他旅程继续。网络失败或回执无法解析时，按原操作标识与内容重试以确认结果。对象级 403/404 需另读旅程确认访问权限。
- pendingRecoveryGroups 每组为 {id,tripId,tripName,opIds,operations:[{id,summary}],reason,canReapply,canDiscard}。retryPending(id) 原样重试首个待处理项；reapplyPending(preview) 仅允许时间无法确认的修改及其同旅程后缀，经确认后用新时间与有序操作标识重提交，保持对象标识及生命周期代次；discardPending(preview) 明确放弃所列后缀并保留未完成草稿；存在未知回执时禁止放弃或重新应用，用户须先明确选择重试以继续提交并确认结果。恢复先等待在途请求结束，确认范围变化抛 RECOVERY_CHANGED（details.preview 为新预览），本机存储成功后才发布新队列。
- 费用编辑按 title/payment/notes/activityId 四组跟踪真实输入，payment 包含金额文本；干净组随共享快照更新，完成等待本机持久化，失败保留输入。旧完整草稿与共享内容不同时需显式恢复。费用名称可空；已支付须有非负有效金额（含零），预计金额可空。

实现于 src/MapView.jsx default component({journey,onEditActivity})，onEditActivity(activityObjectOrNull,initialPatch?)。UI owner 引入即可；地图全视口布局自行 style 在 map.css。

## 实施选择

- 主导航五项 行程/地图/白板/费用/设置；手机底栏五项；白板全视口布局；首页个人设置同组件。
- 归档为个人列表整理，权限由本人控制，共享行程保持可编辑。
- 通知先提供本人设备的协作变化通知（用户主动开启权限；页面保持连接时），无行程闹钟或假送达开关。
- 日期范围、逻辑组、生命周期、永久清除与邀请撤权以正式规则为准。软删除保留，不提供未经决定的到期清理。
- 凭据缺失渠道在 config 标明并返回可操作错误，不生成固定验证码或生产测试登录。

- Service Worker 按构建内容版本预缓存应用 HTML/CSS/JS，地图瓦片和私人 API 不加入共享缓存。应用更新等待旧页面退出；所有未上传修改保存在账号隔离的 IndexedDB。
- trip 与 objects 均在快照附 expressions；临时删除不会删除关联对象，恢复使用最新内容。

- 新计划日使用 planDayId(tripId,{date,ordinal}) 的稳定标识，离线日期预览与服务器一致。较早的改期操作落败时仍建立其活动依赖的日期对象，作为范围外安排保留；命中已删除日期返回 DAY_DELETED，须先恢复。

## 收藏标记与预设（2026-11-03）

favorite 增加可空的 mark: { icon, color }。icon 为 circle / triangle / square / diamond / hexagon / star / heart / flag；color 为 blue / green / coral / amber / purple / rose / sky / graphite。mark 使用独立字段时钟；其余地点字段继续使用 $place 组时钟。

operationSchema.objectType 新增 markPreset。payload 为 { icon, color, name, order }，name 可空且最多 12 字，order 默认为 0。活动预设在旅程内按 icon+color 唯一。修改组合时，服务端在操作事务内更新使用旧组合的收藏，并按 mark 时钟合并；名称修改不改变收藏。删除预设保留收藏标记。收藏按显式设置的组合查找名称，不保存预设引用。mark=null 表示未设置标记，不参与预设匹配；Web 将其显示为黄色星形（star/amber），新收藏始终以 null 创建。用户应用预设或存为预设时显式写入 mark。

费用 date=null 且关联活动仍有效时，以活动所在计划日日期显示和分组；显式 date 保持付款日期。关联活动被删除后，空日期费用显示“未记录日期”。
