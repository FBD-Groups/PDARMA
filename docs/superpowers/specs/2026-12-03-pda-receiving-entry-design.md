# 收货录入（拍照开始）+ 我的收货统计（PDA）— 设计文档

- 日期：2026-12-03
- 范围：PDA Android app 新增两个功能：
  - **收货录入**：单件级收货，对应 RMA web 的 ReceivingEntryDrawer，但流程改成从拍照开始。
  - **我的收货**：本人的收货统计。
- 状态：流程和 UI 示意已与用户确认，待评审文档。
- UI 示意：[PDA 收货模块示意](https://claude.ai/artifact/PNT5Cq5RtY1edZfiPma53q)，每屏一页，共 6 页。
- 约束：**只用 RMA 后端现有接口，不改后端。**

## 1. 背景与原则

1. 大部分员工没有 PDA，**用安卓手机代替扫描枪**，相机就是主要的输入方式。
2. **收货从拍照开始。** 找包裹、建包裹、查收货提醒、查退货单这几步都在后台做，拍照过程中不打断操作员。查到查不到都能继续收货。唯一的例外是收货提醒：保存前必须确认看过（见 §6.7）。
3. **什么都没识别到时，手动输入一个 Tracking 就能开始。**
4. **填不上的字段不显示。** 确认页只显示识别到的内容，再加上后端要求必须由人补的项。
5. 不做打印，PDA 目前打不了。
6. 收货时不建退货单：匹配到退货单就挂上，匹配不到就只收货。后端 `MatchAndReceiveAsync` 已经不再快捷建单。

## 2. 范围

### 做
- 首页新增两个入口：「收货录入」「我的收货」，再加一张「今日我的收货」卡片。
- 收货录入，三步：
  - ① 拍面单，或手动输入 Tracking；
  - ② 拍产品 / 外箱，后台同时查询；
  - ③ 确认保存，需要时进 ③a 补选客户 / 产品。
- 同一个包裹可以连续收多件：保存后回到 ②，或者换包裹回到 ①。
- 我的收货：今日 / 本周 / 本月三档，包括 4 个指标、按时间柱状图、按客户分布、最近录入。

### 不做（YAGNI）
- 打印标签。
- 编辑 / 作废已收的单件。这些在网页端做。
- 收货渠道、退货原因、备注、Condition 以外的初检项、Case No. / Project 等字段。识别不到，PDA 上也不让填。
- 退货单期望清单的浏览和手动选行。
- 离线收货。

## 3. 流程

```
首页「收货录入」
  └─ ① 拍面单 ─────────────┐   手动输入 Tracking ──┐
                           ▼                      ▼
                  后台：识别 Tracking/承运商/客户 → 找包裹（找不到就建）
                        → 查收货提醒 → 查退货单候选
  └─ ② 拍产品 / 外箱（后台继续：条码识别 UPC/SN → 匹配产品）
  └─ ③ 确认保存
        ├─ 缺客户 / 产品 → ③a 补选 → 回 ③
        ├─「保存，下一件」→ ②（同一包裹）
        └─「保存，换包裹」→ ①
```

后台步骤失败时只在 ② 底部显示状态，不弹窗，不挡操作员拍照。只有**保存**时才校验必填项，并在命中收货提醒时要求确认（§6.7）。

## 4. 各屏设计

### 0 首页
- 现有的「码头收货」「收货报表」不变。
- 新增磁贴「收货录入」（打开 ①）和「我的收货」（打开 4）。
- 顶部新增卡片「今日我的收货」：件数、码头包裹数、件/小时。点卡片进入 4。

### ① 拍面单
- 进来直接是全屏相机，顶部是步骤条：① 面单 · ② 产品 · ③ 确认。
- 按快门拍一张面单。拍完马上进 ②，识别在后台进行。
- 底部按钮「没有面单 / 拍不清？手动输入 Tracking」会弹出底部输入框，点「开始收货」后进 ②。这种情况没有面单照片。

### ② 拍产品 / 外箱
- 取景框上方的提示随类别变化：产品类显示「对准产品标签（UPC / SN）」，外箱类显示「拍外箱（可不拍）」。
- 快门上方有 **产品 / 外箱** 切换，拍出来的照片归入当前类别。
- **快门在中间**。左边是「相册」，可以从手机相册选图，和网页版的「上传图片」一样；右边空着。
- 照片列表参照网页版手机全屏拍照（`ReceivingPhotoFullscreenOverlay`）：
  - 缩略图 56dp，放不下时换行，不用横向滑动；
  - 右上角红色 × 删除这张；
  - 顶栏右侧显示「N / 10 张」；
  - 列表上方显示「已拍 N 张 · 产品 a · 外箱 b · 最多 10 张」。
  - 上限 10 张，对齐网页版 `MAX_PHOTOS_PER_ITEM`。拍满后快门变灰。
- 面单照片不出现在这个列表里，它属于包裹，不属于这一件。
- 底部白色面板显示后台进度：Tracking、包裹（含客户和「本次已收 N 件」）、退货单、产品。每项是 ✓、识别中或未找到，**只显示，不阻塞**。
- 主按钮「拍好了，去确认（N 张）」。

### ③ 确认保存
- 收货提醒：已经查到命中时，页面顶部显示橙色横幅和处置说明，只是预览，没有「知道了」按钮。点保存时按本件信息再查一次，命中就弹窗，**必须确认看过**才会保存，规则见 §6.7。
- 照片：缩略图和「补拍」按钮，补拍回到 ②。
- 「已识别」区只列识别到的项：Tracking、包裹（码头已收 / 新建，第几件）、客户、产品（SKU · 产品名）、SN、退货单（单号 · 第几行）。识别不到的项不显示。
  - 客户和产品两行右侧有「改」，点了进 ③a。AI 认错客户时，员工可以在这里改。
- 「没识别到，请选」区只在缺的时候出现，用红框标出：
  - **客户**：包裹没有客户时出现。
  - **产品**：产品没有对上，或者对上多个时出现。必须先选客户。
- **SN 和 UPC / EAN 一个都没有时不能保存**，和网页抽屉一致（`ReceivingEntryDrawer.tsx:1761`）。提示「没识别到 SN 或 UPC，请补拍产品标签」。
- **状况（Condition）**：单选，一点就选中，可以不选。选项来自初检配置里的 Condition 类型，没有选项时整块不显示，见 §6.4。
- **配件**：只有产品设置了收货必须确认配件时才出现，逐项点「有 / 缺」。
- 底部两个按钮：「保存，换包裹」和「保存，下一件」。缺必填项时两个按钮都置灰，上方提示「选好客户和产品才能保存」。

### ③a 补选客户 / 产品
- 页面顶部是「① 客户 / ② 产品」两个标签，下面是搜索框和列表，选中的一项打 ✓，底部按钮「确定」。
- **客户标签始终可以打开**，包裹已经有客户时也能改，但**包裹上一件单件都没有时才能改**（见下）。
- 客户列表沿用 app 现有的客户缓存 `CustomerDirectory`（`GET /api/customers`）。选定的客户在保存时写回包裹，同一包裹后面的件就不用再选。
- **包裹上已经有任何单件（包括本次收的）时，不能在 PDA 上改客户**：
  - 后端改包裹客户只改包裹本身和单件的追踪归属；客户和所在箱子、托盘不一致的单件会被取出来，并取消上架（`ReceivingService.cs:1863-1899`）。**单件本身不跟着改**：产品、SKU、退货单关联、`returnType`（客户名）都还是旧客户的，产品资料又是按客户分的，改完数据就对不上了。
  - 这些要在网页端处理（先作废或改单件，再改客户）。PDA 上客户标签显示「这个包裹已经收过货，改客户请到网页端」，列表置灰。
  - **判断方法**：
    - 本次已经在这个包裹上保存成功过（包括超时后按「已保存」处理的）：直接禁止，不用查。
    - 本次还没保存过：打开客户标签时，用 `GET /api/receiving-unit-details/search?warehouseId=&trackingNumber=&pageSize=100` 逐页往下翻（`trackingNumber` 是包含匹配，会混进别的包裹的单件，接口一页最多 100 条，`ReceivingService.cs:1044, 1165`），本地按 `receivingItemId` 过滤，**找到一条就停、禁止**；翻完所有页（按返回的 `total`）都没有才允许。
    - 查询失败、或者没翻完就中断：按禁止处理。
  - 正常情况下要补选客户的包裹（码头建的、没有客户）上还没有单件，第一页就能确认，基本只多一次请求。
- 包裹上没有单件时可以改。原来有客户的，列表上方提示「会改掉这个包裹的客户」。改客户后，产品、状况选项、配件都按新客户重新查。
- 产品列表来自 `product-options?customerId=`，只列这个客户在产品资料里启用的产品。
- 列表底部说明：找不到产品要先去网页端的产品资料新增，后端规定对不上产品资料就不收。

### 4 我的收货
- 今日 / 本周 / 本月三档切换，标注「仅统计本人录入（当前仓库）」。
- 4 个指标：收货件数、码头包裹数、涉及客户数、平均件/小时。
- 柱状图：今日按小时，本周按天，本月按天（见 §7）。
- 按客户分布：前 3 名，其余合并为「其他」。
- 最近录入：最新 3 条，显示时间、SKU、SN · 客户。明细接口不返回状况，所以不显示状况。

## 5. 复用的后端接口（不改后端）

全部需要 JWT，沿用 `AuthInterceptor`。标 ★ 的接口 PDA 已经接过。

| 用途 | 方法与路径 | 备注 |
|---|---|---|
| ★ AI 识别面单 | `POST /api/analyze` | mode `shipping`，返回 tracking / carrier / 客户信息 |
| AI 识别产品 | `POST /api/analyze` | mode `product`，返回 serial_number / upc_code / sku / condition |
| ★ 传面单照片（新建包裹用） | `POST /api/dock-receiving-photos` | 返回的 url 放进建包裹请求的 `photoPaths: [url]`（列表）。**只有新建包裹能用这个地址**，见 §6.1 |
| 找包裹 | `GET /api/receiving-items/search?warehouseId=&trackingNumberExact=&pageSize=100` | 精确运单号，**不传 status**，本地排除作废（V）；返回 `ReceivingItemRow`（含 customerId / rmaNumber / status / receivedDate）。**不用** `open-items/by-tracking`，见 §6.1。PDA 现有的 `searchItems`（`ReceivingApiService.kt:61-66`）必须传 `receivedDateFrom`、不能传仓库，DTO 只有 ID 和运单号，**不能直接用，要新建一个方法** |
| 读包裹全量字段 | `GET /api/receiving-items/{id}` | 改客户前用 |
| ★ 建批次 | `POST /api/receiving-batches` | 包裹找不到时用 |
| ★ 关批次 | `POST /api/receiving-batches/{id}/close` | 退出收货录入时关闭本次自动建的批次，见 §6.1 |
| ★ 建包裹 | `POST /api/receiving-items` | `{ receivingBatchId, trackingNumber, carrier }` |
| 包裹面单照片 | `POST /api/receiving-items/{id}/photos` | 面单照片挂到包裹上 |
| 改包裹客户 | `PUT /api/receiving-items/{id}` | `ReceivingItemUpdateRequest`。**全量覆盖**：没带的字段会被清空，必须把读到的 Carrier / Tracking / RMA No. / 工单号 / 托盘号 / Condition / 重量原样带回，只改 `CustomerId` / `CustomerName` |
| ★ 收货提醒 | `GET /api/receiving-alerts/match?trackingNumber=&serialNumber=&rmaNumber=`、acknowledge | 沿用 PDA 已有的 `ResponseBody` 解析写法；DTO 补 `serialNumber` / `rmaNumber`，规则见 §6.7 |
| 包裹的单件 | `GET /api/receiving-unit-details/search?warehouseId=&trackingNumber=` | `trackingNumber` 是包含匹配，本地按 `receivingItemId` 过滤。一页最多 100 条，用 `pageSize=100`。用在两处：③a 改客户前查包裹上有没有任何单件（§4）；保存结果不确定时核对（可加 `serialNumber=`，同样是包含匹配，§6.5） |
| 退货单候选 | `GET /api/return-orders/match-candidates?tracking=&warehouseId=` | |
| 上传单件照片 | `POST /api/receiving-photos` | multipart，字段名 `files`，返回 `{ urls }` |
| 产品匹配 | `GET /api/receiving-unit-details/product-match?customerId=&upc=&ean=&sku=` | |
| 产品候选 | `GET /api/receiving-unit-details/product-options?customerId=` | |
| 必确认配件 | `GET /api/receiving-unit-details/required-accessories?productId=&sku=` | |
| 初检表单 | `GET /api/initial-inspection-options/receiving-form?customerId=` | 取 Condition 选项 |
| **保存单件** | `POST /api/return-orders/match-and-receive` | `{ unit, returnOrderDetailId? }`，返回 201 |
| 统计 | `GET /api/reports/daily-throughput` | 见 §7 |
| 最近录入 | `GET /api/reports/daily-throughput/details` | `stage=Receiving&detailActor=…` |
| ★ 客户列表 | `GET /api/customers` | 已有 `CustomerDirectory` 缓存 |

## 6. 关键逻辑

### 6.1 面单 → 包裹
1. 拍照后，复用码头收货的识别链：
   - ML Kit 条码优先，再 `/api/analyze`（mode `shipping`）；
   - Tracking 用 `sanitizeTracking` / `shortenFedExTracking` 清洗；
   - 承运商用 `normalizeCarrier`；
   - 客户用 `resolveCustomerFromAnalyze` / `matchCustomerByCodeOrAlias`。**只有拿到非空 `customerId` 才算识别到客户**；只有代码、没有对上客户的，当作没识别到。
2. 用 `GET /api/receiving-items/search?warehouseId=当前仓库&trackingNumberExact=运单号` 找包裹，**不传 `status`**，返回后本地排除作废的（`status == "V"`）。
   - 包裹状态只有三种：O（Open）、C（Closed）、V（作废）（`ReceivingStatuses.cs:14-16`）。
   - **C 状态的包裹也要找到**：码头派发批次时，会把批次里 Open 的包裹都改成 C（`ReceivingService.cs:398-403`）。码头收完、派发之后才轮到单件收货是正常流程；后端收单件只拦作废的包裹（`:1259`），C 状态照样能收。如果只查 O，派发过的包裹全都查不到，PDA 会重复建一个没有 RMA、没有客户的包裹。
   - **不用** `open-items/by-tracking`：它不看状态（这一点是对的），但只取最新一条（`ReceivingService.cs:872`）。同一运单如果有一个较早的有效包裹和一个较新的作废包裹，它只会返回作废的那个，较早的有效包裹就漏了。
   - **有结果**：在排除作废后的列表里取 `receivedDate` 最新的一个（O 或 C 都行），用它的 `receivingItemId`、客户和 RMA No.。
   - **没有时间限制，但旧包裹要提示**：承运商重复使用运单号、或者旧退货面单又被用一次时，新到的货会挂到很久以前的包裹上，带上旧客户和旧 RMA。网页端 `open-items/by-tracking` 也是这样，不算倒退。
     - ② 的包裹状态里显示包裹的收货日期。
     - 收货日期超过 **30 天**的，包裹状态标橙色「这个运单 X 月 X 日已有包裹，不是同一票货请到网页端处理」，仍然复用，不打断员工。天数见 §11。
     - PDA 上没有「不用这个包裹、另建一个」的出口：旧包裹已经有单件，客户也改不了（§4 ③a）。这种情况交给网页端，和网页端现状一致。
   - **确认没有结果**（请求成功、排除作废后列表为空）：自动「建批次 + 建包裹」，参照网页抽屉的 `handleCreateNewPackage`。
   - **请求失败或超时**：**不自动新建**，避免重复建包裹。② 的包裹状态显示「查询失败」和「重试」按钮；保存时如果仍然没有包裹，提示先重试。
   - 自动新建的规则：
     - 承运商猜不出就填 `Other`。
     - 建包裹时直接带上识别到的 `customerId` / `customerName`，以及面单照片：先传 `/api/dock-receiving-photos`，再在建包裹请求里带 `photoPaths: [url]`（字段是列表，不是 `photoPath`），和码头收货一样。这样省掉后面的 PUT 和挂照片两次调用。验收时要重新读包裹详情，确认照片 URL 确实挂上了。
     - 来源：面单条码读出 Tracking 的填 `Barcode`，AI 识别出的填 `AI`，手动输入的填 `Manual`，和码头收货一致。
     - 批次：同一次进入收货录入只建一个批次，后面新建的包裹都挂在它下面，避免每个包裹一个批次、留下一堆打开的批次。网页版是每个包裹一个批次。批次的保存、复用和关闭见第 6 点。
     - 网页版这里要人确认，PDA 按「不打断」原则直接建。
   - **建包裹失败或超时后重试**：后端建包裹没有防重复，超时的请求可能其实已经建好了。所以重试前**先重新查一次包裹**（同上面的 search），查到就用它，查不到才再建。
3. **面单照片传哪个地址，要等查到包裹以后再定**。两个接口只认各自上传接口返回的地址，传错都返回 400 `{ error }`：
   - 建包裹只认 `/api/dock-receiving-photos` 的地址（`ReceivingEndpoints.cs:69-71`）；
   - 挂到已有包裹只认 `/api/receiving-photos` 的地址（`ReceivingEndpoints.cs:192-194`）。
   - 码头收货是拍完马上传到 dock 地址（`DockReceivingViewModel.kt:129-133`）。**不能照搬这段**：拍完先把照片留在本地，查包裹有了结果再按下面两种情况上传。
   - 新建包裹：传 dock 地址，放进建包裹请求（见上）。
   - 已有包裹：先传 `/api/receiving-photos`，再 `POST /api/receiving-items/{id}/photos`（`{ urls }`）挂上。手动输入 Tracking 时没有面单照片，跳过。
     - **同一个包裹本次只挂一次**：本地记下已经挂过面单照片的包裹 ID。同一次收货录入里再扫到这个包裹，不再挂。
     - 这个接口只允许 Open 的包裹，C 状态返回 409（`ReceivingService.cs:1773-1774`）。查到的包裹是 C 时直接不挂；查到时是 O、挂照片前刚好被派发而返回 409 的，也一样跳过，记日志，不提示。
     - 包裹照片最多 10 张，码头收货拍的照片也算在内。**只有「照片已满」的 400 才跳过、不提示**（纯字符串，开头是 `A receiving item can have at most`，`ReceivingService.cs:1785`），面单照片不是必需的。其他 400（比如地址不对）记日志，并在 ② 的包裹状态里显示「面单照片没挂上」，不挡收货。
4. 客户来源按优先级：AI 从面单识别出的客户（非空 id）→ 退货单候选上一致的客户（和网页 `agreedCandidateCustomer` 一样）→ 操作员在 ③a 补选。
   - 包裹在数据库里已经有客户时，直接用包裹的客户，AI 和退货单的结果只在包裹没有客户时才用。
   - 什么时候写回包裹，见 §6.5 保存顺序。
5. **「本次已收 N 件」**：只计本次在这个包裹上保存成功的件数，纯本地计数。每保存成功一件加 1，换包裹（回到 ①）清零。
   - 不显示「本包裹一共已收几件」：单件搜索的 `trackingNumber` 是包含匹配（`ReceivingService.cs:1044` 用 `Contains`），会把运单号包含它的其他包裹也算进去；按运单号统计也分不出同一运单号的旧包裹和这次新建的包裹。要准确只能翻页取结果、按 `receivingItemId` 本地计数，本期不为一个数字多做翻页请求。
6. **本次自动建的批次：保存、复用、关闭**
   - 只管**本次收货录入自己建的**批次。查到的已有包裹所在的批次，一律不碰，不参与自动关批。
   - DataStore 里存的是**待关批次列表**（每条带批次 ID 和仓库 ID），不是单条记录，新批次不会把还没关掉的旧批次冲掉。
   - 建批次成功后，批次 ID 存进 ViewModel，同时加进待关批次列表。
   - 本次后面新建包裹都复用这个批次。建包裹返回 409（批次已不是 Open，比如被网页端关了）时，把它从列表里删掉，新建一个批次再建包裹。
   - 批次建成功、包裹建失败：重试时复用同一个批次 ID，不重新建批次。
   - 每次进入收货录入都用新批次，**不复用**上次留下的待关批次，它们只等补关。
   - **退出收货录入时关批**（返回首页、换仓库、退出登录都算），调用 `POST /api/receiving-batches/{id}/close`：
     - 成功、返回 409（已经不是 Open）或 404（批次不存在）：从列表里删掉；
     - 其他失败（网络等）：保留，不挡退出。
   - **补关**：**登录成功后**，以及进入收货录入时，在后台把列表里的批次逐个关一次，规则同上。这样关批失败或 app 被杀掉，下次也能收尾。
     - 补关开始时**先取一份列表快照**，只关快照里的批次，并且**排除本次正在用的批次 ID**。否则补关还在跑的时候本次刚建了批次并加进列表，会被一起关掉，后面建包裹 409、多建一个批次。
     - 不在 app 启动时补关：登录状态只在内存里，没有自动登录（`SessionManager.kt:16`），启动时还没有 token。
   - **建批次超时**：可能其实已经建好，但拿不到 ID，没法记进列表，会留下一个空的 Open 批次。现有接口查不到「我刚建的批次」，本期接受，网页端可以手动关。
   - 这和 PDA 码头收货「退出就关批」的做法一致。后端派发要求批次先关闭（`ReceivingService.cs:392`），不关就派发不了。

### 6.2 产品
SN / UPC / SKU 的来源（每拍一张产品类照片就在后台跑一次，结果合并，先到的不被后到的空值覆盖）：
1. **ML Kit 条码**：现有 `MlKitBarcodeDecoder` 只有 `decodeTracking()`，只返回一个像运单号的值，不够用。要新增一个方法，返回照片里**所有条码及其格式**。分类规则：
   - UPC-A（12 位）→ `upc`；EAN-13 → `ean`。后端会把 12 位和 13 位互相补全（`ReceivingProductMatcher.cs:44-45`），放哪个字段都能对上。
   - UPC-E → **在手机上按标准规则展开成 12 位 UPC-A** 再放进 `upc`。后端只补全 12 / 13 位，原样发 UPC-E 永远对不上产品资料里的 12 位 UPC。ML Kit 返回的 UPC-E 位数没有核实（见 §11），按长度处理：
     - 12 位：已经是展开好的 UPC-A，原样放进 `upc`；
     - 8 位（数制位 + 6 位 + 校验位）：展开，重算校验位，和原来的不一致就丢弃；
     - 7 位：第一位是 0 或 1 时按「数制位 + 6 位」处理，展开后补算校验位（没有原校验位可比）；第一位不是 0 / 1 就丢弃（可能是「6 位 + 校验位」，无法确定）；
     - 6 位（只有中间 6 位）：数制位按 0，展开后补算校验位；
     - 其他长度：丢弃。
   - EAN-8 → 原样放进 `ean`，只能精确匹配（产品资料里录的也是这 8 位才对得上）。
   - **SN 候选**：只看一维码（Code128 / Code39 / Code93 / ITF / Codabar），**不看**二维码（QR / DataMatrix / PDF417 / Aztec），产品上的二维码多半是网址或 GS1 串。再排除：
     - 和本件 UPC / EAN、包裹 Tracking 相同的值；
     - 像网址的（含 `://` 或以 `www.` 开头）、GS1 串（以 `]C1` 开头，或含 GS 分隔符 `\u001D`）；
     - 少于 6 位的。
2. **`POST /api/analyze`（mode `product`）**：后端已支持，返回 `serial_number`、`upc_code`、`sku`、`condition` 等，网页抽屉也在用。SKU 只能从这里来。
3. **SN 以 AI 的 `serial_number` 为准，条码用来确认或纠正**：
   - AI 给了 SN：条码候选里有和它只差大小写、空格、易混字符（`O/0`、`I/1`）的，用条码的值（条码不会读错字）；没有就用 AI 的值。
   - AI 没给 SN（或 AI 请求失败）：条码候选只剩一个时用它；剩多个时不猜，SN 留空。
   - 理由：产品标签上常同时印着 P/N、型号等一维码，「取最长」很容易把它们当成 SN。SN 错了，退货单上带 SN 的行对不上，单件就悄悄没挂上退货单；SN 重复检查和提醒精确查询也都按错的值来。
   - UPC / EAN 仍以条码为准，条码没读到才用 AI 的 `upc_code`。
4. 外箱类照片不做产品识别。

匹配：
- 有客户、又有 UPC / EAN / SKU 时，调用 `product-match`，返回 `{ matchedBy, products: [{ productId, sku, productName, upc, ean, models }] }`：
  - 唯一命中：直接用；
  - 0 个或多个：在 ③ 出现产品补选。
- **产品一确定（不管是自动唯一命中还是手选），保存时都带 `productId` 和 `sku = 这个产品的 sku`**，不再发 AI 读到的 SKU。和网页抽屉一样（`ReceivingEntryDrawer.tsx:1826`：「SKU 以产品资料为准」）。
  - 原因：后端挂退货单时比较的是**退货单行的 SKU 和请求里发的 SKU**（`ReturnOrderService.cs:798-802`）。条码命中产品 `A1`、AI 读到的 SKU 却是 `A1-BLK` 时，如果照发 AI 的 SKU，后端判定不一致，PDA 自动去掉退货单重存，单件存上了但没挂上退货单，员工看不出来。
  - 后端即使指定了 `productId`，也要求请求里的 UPC / EAN / SKU 能对上某个产品；只带 `productId`、而扫到的 UPC 对不上任何产品时，保存仍会失败。
- **手选产品后的条码处理**：后端先按 UPC / EAN 找产品，条码一个都没命中才查 SKU（`ReceivingProductMatcher.cs:59`）。如果误扫的 UPC 命中了产品 A，员工手选产品 B，旧 UPC 会把候选锁在 A，提交 B 就返回 `NotMatchedError`。所以：
  - 手选的产品**在这次条码匹配的候选里**（`product-match` 返回的 `products` 里有它）：保留扫到的 UPC / EAN。这时条码是对的，只是对上了多个产品。
  - **不在候选里**（条码没命中任何产品，或者命中的是别的产品）：**清掉 UPC / EAN**，只带 `productId` 和 `sku = 选中产品的 sku`。SN 保留。
    - 清掉以后如果也没有 SN，就碰上「SN 和 UPC / EAN 至少一个」的规则（§4 ③），不能保存。提示「条码对不上所选产品，又没有 SN，请补拍产品标签，或到网页端处理」。`product-options` 不返回 UPC，没法用选中产品的 UPC 补上。
  - 产品定下来以后（不管是自动命中还是手选），用最终产品的 SKU **重新做退货单匹配**（§6.3）。

### 6.3 退货单
- 用 `match-candidates` 取候选。接口按 Tracking 查已确认或收货中的退货单，最多 20 张，每张带明细行：`sku`、`serialNumber`、`matchStatus`、`matchedReceivingUnitDetailId`。
- 匹配规则**照搬网页 `findAutoMatchDetail`**（`rma-frontend/client/src/lib/returnOrder.ts`），和后端导入用的规则一致：
  - 只看 `matchStatus == "Unmatched"` 的行；
  - 行上有 SN：和本件 SN 比较（去空白、忽略大小写），相等就直接选它；
  - 行上没有 SN：本件没有 SKU 就跳过；SKU 相等（去首尾空白、忽略大小写）的第一行优先，其次是 SKU 为 `UNKNOWN` 的通配行；
  - 都没有：不带 `returnOrderDetailId`，只收货。
- 每保存成功一件，就把用掉的那一行在本地标成已匹配，避免同一包裹的下一件又选中这一行、被 409 拒。
- **带了 `returnOrderDetailId` 的保存，只要返回 400 或 409，就自动去掉 `returnOrderDetailId` 再保存一次**，只收货。例外：保存结果不确定期间不走这条，按 §6.5 处理；§6.5 判定「结果不确定」结束后，恢复这条规则。退货单永远不挡收货，事后在网页端补匹配。
  - 不去分辨是不是退货单的错：退货单校验和单件本身的错误（SN 重复、包裹作废等）状态码相同，文字也没有统一前缀，分不准。
  - 如果是单件本身的错，第二次保存会报同样的错，再按 §6.6 处理。多一次请求，换来不漏挂、也不误判。
  - 第二次保存成功时，在 ③ 底部轻提示「已收货，退货单没挂上，请到网页端补匹配」，不挡下一件。
- ② 里「还差 N 件」= 候选退货单上 `Unmatched` 的行数。
- 不在 PDA 上手动选行：选行会打断操作员。

### 6.4 Condition 与其他初检项
- 客户确定后，调用 `receiving-form?customerId=`。返回 `{ conditionTypeCode, types[], values[{ typeCode, id, name, nameZh, … }] }`，从 `values` 里筛出 `typeCode == conditionTypeCode` 的项，作为状况的单选按钮。中文界面显示 `nameZh`，没有就显示 `name`。
- 客户配了自己的选项时，后端只返回客户的选项，所以选项可能为空。**为空就整块不显示。**
- 状况**不是必填**（后端不要求），没选也能保存。
- **提交选项的 `name`**（不是 `nameZh`），和网页抽屉一致（`ReceivingEntryDrawer.tsx:1089`）。
- **长度不能超过 32 个字符**：单件的 Condition 列最长 32（`RmaDbContext.cs:679`），后端保存前不校验长度，超长会在写库时报错，PDA 收到的是看不懂的 409 或 500。所以 `name` 超过 32 个字符的选项不显示，并记一条日志。
- AI 识别出的 `condition` 照搬网页的 `CONDITION_FROM_AI_CANDIDATES` 映射表（`ReceivingEntryDrawer.tsx:1086`）找对应选项的 `name`，找到才预选，不自动造新值。
- 其他初检类型 PDA 不显示、不提交，后端 `TryAddUnitAsync` 也不要求必填。

### 6.5 保存
请求体：

```
POST /api/return-orders/match-and-receive
{
  unit: {
    receivingItemId,
    status: "Received",         // 网页抽屉固定传这个；不传后端会存 null
    serialNumber?, upc?, ean?,  // SN 和 UPC / EAN 至少一个
    sku, productId,             // 产品确定后：产品资料的 sku 和 id，见 §6.2
    condition?,                 // 选项的 name，≤ 32 字符，见 §6.4
    receivingChannel,           // 用包裹承运商；没有就填 "Other"
    returnType,                 // = 客户名，和网页抽屉一致
    quantity: 1,
    photoPaths: [url...],       // /api/receiving-photos 返回的 url，产品和外箱都放进来
    accessoryChecks?            // [{ accessoryId: Guid, present: Boolean }]，见下
  },
  returnOrderDetailId?
}
```

- **配件**：`required-accessories` 返回 `{ productId, productSku, accessories: [{ id, code, name }], confirmRequired }`。
  - `confirmRequired = true`：③ 显示配件区，每项都要点「有 / 缺」，保存时带 `accessoryChecks`。
  - `confirmRequired = false` 或 `accessories` 为空：不显示，不带。
- **序列化**：共享 `Json` 没开 `encodeDefaults`（`NetworkModule.kt`）。kotlinx.serialization 比较的是**当前值和字段声明的默认值**，相等就不发，分不出调用方有没有显式传参。所以只在构造时显式写 `status = "Received"` 不够，只要 DTO 里也声明了 `= "Received"`，照样发不出去。
  - 规则：**必须发出的字段不要声明默认值**（`val status: String`、`val quantity: Int`），由调用方必传；或者在字段上加 `@EncodeDefault(EncodeDefault.Mode.ALWAYS)`。可空、不传就等于 null 的字段，仍然用 `= null` 默认值。
  - 两个字段影响不同：缺 `quantity` 时后端补成 1（`ReceivingService.cs:1323`），没有影响；缺 `status` 时后端存 null，**保存照样返回 201，但单件状态是错的**。
  - 现有 `CreateItemRequest.source = "AI"` 同理：传 `"Manual"` 能发出去，传 `"AI"` 反而发不出去。按同一规则修。
  - 验收看**实际发出的 JSON**（MockWebServer 取请求体断言），不能只检查 Kotlin 对象的值。

保存顺序：
1. 照片拍完就在后台上传，保存时等所有上传完成。
2. **把客户写回包裹**（后端保存单件时只看数据库里包裹的客户，`TryAddUnitAsync` 不接收请求里的客户）。先 `GET /api/receiving-items/{id}` 读包裹，然后：
   - **数据库里包裹没有客户、PDA 有客户**（不管来自 AI、退货单还是 ③a）：带着全部原字段 `PUT /api/receiving-items/{id}`，只替换客户。不能只发客户字段，否则其他字段会被清空。
   - **数据库里包裹已经有客户**，而员工没有在 ③a 主动改客户：**不写**，改用数据库里的客户。如果和 PDA 手上的不一样（比如另一台手机刚写过），按数据库的客户重新查产品、状况选项、配件，停在 ③，提示「包裹客户已是 X，请核对产品后再保存」。
   - **员工在 ③a 主动改了客户**（只有 §4 ③a 允许改的情况才会走到这里）：PUT 之前**按 §4 ③a 的方法再查一次包裹上有没有单件**（打开标签和保存之间可能有别的手机存了一件），有就不写，停在 ③ 提示「这个包裹刚有人收了货，改客户请到网页端」。没有就照样 GET 后带全部原字段 PUT，覆盖原来的客户。
   - 数据库里的客户已经和 PDA 的一样（比如新建包裹时就带上了）：不用写。
   - **PUT 之后再 GET 一次**：后端 PUT 没有并发控制（`ReceivingService.cs:1847-1866` 直接覆盖，没有版本号），先读后写只能缩小、不能消除两台手机互相覆盖的窗口。两台手机都读到「没客户」，会都写，后写的赢。所以写完再读一次：
     - 客户和自己写的一样：继续。
     - 不一样（被别人在这之后改了）：改用读到的客户，按它重新查产品、状况选项、配件，停在 ③ 提示「包裹客户已是 X，请核对产品后再保存」。
   - **已知风险**：全量 PUT 会把读到的 RMA No. / 工单号 / 托盘号等原样写回。如果有人恰好在 GET 和 PUT 之间（通常不到一秒）在网页上改了这些字段，会被冲掉。现有接口没有只改客户的办法，本期接受。
3. 用第 2 步读到的包裹 Tracking 和 RMA No. 做收货提醒检查（§6.7 规则 2）。
4. 调用 `match-and-receive`。

**保存结果不确定时（超时、断网、网关返回 502 / 503 / 504）不能直接重试**：后端单件保存没有防重复，超时的请求可能其实已经存上了。网关错误时请求可能已经到了后端，和超时一样算结果不确定；后端自己返回的 500 才是确定没存上（§6.6）。
进入「结果不确定」后，整个流程只有下面这些步骤，**不再回到 §6.3 的去掉退货单重试，也不会因为 §6.6 的「超时 → §6.5」再次进来形成循环**：

- **有 SN**：等 3 秒（让可能还在执行的原请求先结束），然后自动重试**一次**，**原样带上** `returnOrderDetailId`（如果有）。
  - 返回 201：成功。
  - 返回 409「SN … 已在本包裹录入」：进**核对窗口**。不走 §6.3：后端先查 SN 重复、后校验退货单（`ReceivingService.cs:1264` 在 `ReturnOrderService.cs:999` 之前），去掉退货单再存只会得到同样的 409。
  - 重试**又是**超时 / 502 / 503 / 504，或者返回 403：不再自动重试，进**核对窗口**。
  - 重试返回 401：按 §6.6 跳回登录页，这一件的状态丢失。重新登录后再录这件，如果上次其实存上了，会得到普通的 SN 重复错误（不会写错数据，只是「本次已收」少算一件、提醒少补一次 acknowledge，后端保存时已把提醒标成 Received）。本期接受。
  - 返回其他错误：说明原请求没存上（存上了会先报 SN 重复；SN 检查之前只有「包裹不存在 / 已作废」两种检查，`ReceivingService.cs:1257-1260`），**「结果不确定」到此结束**，之后按 §6.3 / §6.6 正常处理，包括 §6.3 的去掉退货单重试。
- **没有 SN**：不自动重试，直接进**核对窗口**。没有 SN 时后端不查重复，自动重试可能多存一件。

**核对窗口**：
- 用 `GET /api/receiving-unit-details/search?warehouseId=&trackingNumber=&pageSize=100` 查单件（有 SN 时再加 `serialNumber=`），本地按 `receivingItemId` 过滤。`trackingNumber` 和 `serialNumber` 都是包含匹配（`ReceivingService.cs:1044-1045`），所以用 100 条一页，免得别的包裹的单件把本包裹的挤出第一页。
- **有 SN**：再按 SN **精确比较**（去空白、忽略大小写），后端重复检查是精确相等（`:1265`）。显示那条单件的录入时间和 SKU，问「这个 SN 已经在本包裹里（HH:mm 录入），是刚才超时那次存上的吗？」。
  - 「是，下一件」：按成功处理。
  - 「不是」：显示 SN 重复错误，停在 ③。
  - 查不到这个 SN（说明没存上）：直接回 ③，提示「上次没存上，请重新保存」。
- **没有 SN**：「网络超时，不确定这件是否已保存」，列出本包裹最新 3 条单件（时间和 SKU），三个按钮「已保存，下一件」「重新保存」「刷新」。
  - **点「重新保存」时先重新查一次单件列表**：超时往往是服务器慢，原请求可能在窗口打开之后才提交。如果比打开窗口时多出了本包裹的单件，不保存，刷新列表并提示「刚出现一条 HH:mm 的单件，可能就是上次那件」，让员工再选一次。
  - 「重新保存」带不带退货单，**只看超时的那次请求本身有没有带** `returnOrderDetailId`（超时的可能是 §6.3 去掉退货单后的那次重试，那就不带）：
    - 那次**没带**：「重新保存」就是普通保存。
    - 那次**带了**：带着同一个 `returnOrderDetailId` 重新保存，**不去查 `match-candidates` 判断**。退货单的最后一行被匹配后，整张退货单会变成 Received（`ReturnOrderService.cs:828`、`ReturnOrderRules.cs:165-169`），`match-candidates` 只返回已确认 / 收货中的退货单（`ReturnOrderService.cs:877-878`），这时整张单都查不到了，没法判断。直接带着它保存，让后端判断：
      - 201：上次确实没存上，这次存上并挂上了退货单。
      - 返回退货单相关的 409（「该明细行已被匹配」「退货单当前为 Received…」等，`ReturnOrderService.cs:774-789`）：**很可能是上次已经存上、占用了这一行**。不走 §6.3 的去掉退货单重试，回到核对窗口，提示「退货单那一行已经被匹配，上次很可能已经存上了」，按钮换成「已保存，下一件」（默认）和「不挂退货单保存」。
      - 其他错误：按 §6.6 处理。
- 单件行只有 `createdAt`、没有录入人（`ReceivingService.cs:133-152`），PDA 判断不了是谁存的，所以交给员工看时间判断。`createdAt` 是服务器时间（`:1301`），服务器和仓库不在同一时区时显示的时间会和手机对不上；和 §7 一样，本期按同时区处理。

**按成功处理**时：「本次已收」加 1，补调收货提醒的 acknowledge（§6.7），**重新取一次 `match-candidates`** 刷新退货单行的状态（不在本地直接标成已用：超时的那次请求可能是去掉退货单后的重试，那一行其实没挂上）。重新取失败时，退回到本地把那一行标成已用，宁可下一件少挂一行，也不要拿它去撞 409。结果不确定期间不调 acknowledge。

**已知风险**：等 3 秒不能完全防止同一 SN 存两次。后端没有 (包裹, SN) 唯一索引（`RmaDbContext.cs:669`），不带退货单的保存也不加锁。服务器慢到超过 30 秒读超时再加 3 秒时，原请求和重试可能都通过重复检查。很少见，本期接受，网页端可以作废多出的一件。

**产品 / 外箱分类只在 PDA 本地**，用来计数和显示，后端只存 URL 列表，不存分类。

### 6.6 错误处理（中文提示）

**错误体有两种格式**：大部分接口直接返回一个 JSON 字符串，比如产品匹配、SN 重复、包裹作废、退货单匹配校验；只有照片 URL 校验返回 `{ "error": "…" }`。两种都要解析。
- 现有 `ReceivingRepository.errorFrom`（`ReceivingRepository.kt:307-310`）只解析 `{ error }`，纯字符串的错误体会被丢掉、只剩「xxx (409)」。新仓库要用一个两种都能解析的公共函数，现有码头收货也一起换上。

产品匹配的错误文本是**英文常量**（`ReceivingProductMatcher` 里的 `NoCodeError` / `NoCustomerError` / `NotFoundError` / `AmbiguousError` / `NotMatchedError`）。要按这些固定字符串判断该打开哪个补选，显示对应的中文，不能只看 HTTP 状态码。

包裹作废和包裹不存在两种错误也是英文，按**固定开头**识别：
- 409 `This receiving item has been voided`（`ReceivingService.cs:1260`）；
- 400 `Receiving item not found`（`ReceivingService.cs:1258`）。

带了 `returnOrderDetailId` 的保存先按 §6.3 去掉退货单重试一次，下表是重试后（或本来就没带退货单）仍然失败时的处理。

| 情况 | 提示 / 处理 |
|---|---|
| 409「SN … 已在本包裹录入」 | 上一次保存结果不确定时进 §6.5 的核对窗口，由员工判断；否则原样显示（后端本身是中文），停在 ③ |
| `NoCustomerError` | 「包裹没有客户，请先选客户」，打开客户补选 |
| `NotFoundError` / `NotMatchedError` | 「这个客户的产品资料里没有这个产品，请从列表选；列表里也没有就先去网页端新增」，打开产品补选 |
| `AmbiguousError` | 「对上多个产品，请选一个」，打开产品补选 |
| `NoCodeError` | 「没识别到 UPC / SKU，请从列表选产品」，打开产品补选 |
| 400 配件未确认 | 滚动到配件区，并标红 |
| 包裹已作废（409 `This receiving item has been voided`）或包裹不存在（400 `Receiving item not found`） | 按 §6.1 重新查包裹（排除作废），没有就新建，然后停在 ③，提示「这个包裹已作废，已换到新包裹，请重新保存」 |
| 其他 400 / 409 | 原样显示后端文字，停在 ③ |
| 500（后端自己返回的） | 「保存失败（服务器错误），请重试；一直失败请到网页端录入」，停在 ③。后端整个保存在一个事务里（`ReturnOrderService.cs:992-1000`），500 时什么都没存上，可以放心重试。带退货单时，写库失败会被后端报成 409「该收货件刚被他人匹配」（`ReturnOrderService.cs:1014-1017`），去掉退货单重试后才露出 500 |
| 超时、断网、502 / 503 / 504（结果不确定） | 按 §6.5「保存结果不确定」处理 |
| 401 | 沿用 `SessionManager.expire()`，跳回登录页 |
| 后台查询失败 | 只在 ② 的状态里显示「未找到 / 失败」，保存时再拦 |
| 照片上传失败 | 缩略图上显示重试图标，保存时提示有照片没传上 |

### 6.7 收货提醒（保存前必须确认）

后端保存单件时会自动把匹配到的提醒标成 Received（`ReceivingService.cs:1331` 的 `MarkReceivingAlertReceivedAsync`），不管员工有没有看过。所以数据库里的 Received 不能证明员工看过处置说明，**必须由 PDA 在保存前拦住**。规则和 PDA 现有码头收货的提醒门禁一致（`DockReceivingViewModel.gateOnReceivingAlert`）：

后端两个相关行为（都已对照代码）：
- **查询**（`GetReceivingAlertMatchAsync`，`ReceivingService.cs:1532`）：只返回符合条件的**最新一条**。传了 SN 时只要「规则 SN 等于它或规则不限 SN」（`:1540`）；**没传 SN 时不限制**，可能查到绑定**别的 SN** 的提醒。RMA 同理（`:1541`）。
- **保存时自动流转**（`MarkReceivingAlertReceivedAsync`，`:1632`）：从仍是 Active 的提醒里挑符合条件的最新一条标成 Received。传了 SN 时同样是「SN 相等或不限 SN」；**没传 SN 时只接受「规则不限 SN」**。RMA 同理。

两者在**有 SN、有 RMA 时条件完全一样**；缺 SN 或缺 RMA 时，查询的范围比后端流转的范围大。所以：
- 不能「先确认、后保存」：同一运单有通用提醒 G 和针对本件 SN 的提醒 S，查询返回较新的 S。如果先 acknowledge S，保存时后端会再挑中 G 标成 Received，员工只看过一条，两条都关了。
- 不能拿「宽查询」的结果当作「后端会关的那条」：本件没有 SN 时，宽查询可能返回别的件的 S，而后端保存时关的是员工没看过的 G。如果再 acknowledge S，S 真正那件到货时就弹不出来了。

**做法：保存前专门查「后端这次保存会关的那条」。** 查询接口传了值就是「等于它或为空」，那么缺的字段传一个不可能出现的占位值（常量，比如 `__PDA_NONE__`），查询就只剩「规则为空」的提醒，和后端流转的条件完全一致。这是只读查询，不改任何数据。依赖上面 `:1540-1541` 的写法，要有一条仓库层测试锁住这个请求。

PDA 的 `ReceivingAlertDto` 现在没有解析 `serialNumber` / `rmaNumber`，要补上（后端 `ReceivingAlertDto` 有这两个字段，`ReceivingService.cs:79`），用来判断宽查询的结果属不属于本件。

现有 `ReceivingRepository.matchAlert`（`ReceivingRepository.kt:248`）只收 Tracking 一个参数，而且把查询失败也变成「没有提醒」。收货录入要新写一个查询方法：带 SN / RMA 参数，并且**区分「没有提醒」和「查询失败」**（规则 5 要用）。码头收货继续用原来的方法。

规则：
1. **横幅只是预览**：拿到 Tracking 后在后台用 `match?trackingNumber=` 查一次，命中就在 ② 的状态区和 ③ 顶部显示横幅和处置说明。**横幅上没有「知道了」，不调 acknowledge**：这时还不知道本件 SN，查到的可能是别的件的提醒。
2. **保存前确认**：在 §6.5 第 2 步读完包裹之后，并行查两次，先等两次都结束，期间保存按钮显示「检查收货提醒…」，不能重复点。
   - **Tracking 和 RMA No. 用刚读到的包裹数据库里的值**，不用 ① 时记下的值：后端关提醒用的是数据库里包裹的 Tracking 和 RMA No.（`ReceivingService.cs:1331`），中途有人在网页上改过就会不一样。
   - **精确查询**（决定要不要 acknowledge）：`trackingNumber` + 本件 SN（没有就传占位值）+ 包裹 RMA No.（没有就传占位值）。结果 C 就是后端这次保存会关掉的那条。
   - **宽查询**（只为多提醒一句）：`trackingNumber` + 有值的 SN / RMA，不传占位值。结果记为 W。
   - C 和 W 都没有：直接保存。
   - 有任何一条：弹窗显示处置说明，只有「知道了」一个按钮，关掉弹窗不保存。
     - C 显示在前，点「知道了」后把 C 的 ID **记在本地**，保存成功后要 acknowledge。
     - W 和 C 不是同一条时（W 绑定了别的 SN / RMA，本件不会关它），也一起显示，标注「这条提醒针对 SN xxx / RMA xxx，本次保存不会关闭它」。**W 不记、不 acknowledge**，留给真正那一件到货时再弹。
   - **同一件重试时不重复弹**：员工点过「知道了」的提醒，连同它当时的身份（C 还是 W）记在本地，**只对当前这一件有效**。确认后如果保存因为别的原因失败（产品、配件等），重试时查到的提醒已经以**同样身份**记过，就不再弹窗，直接保存；C 照样要在保存成功后 acknowledge。
     - **保存成功、或者回到 ② 开始下一件时清空**。不能按包裹记：同一包裹第 1 件没有 SN 时，针对 SN-B 的提醒 S 是作为 W 顺带显示的；第 2 件正好是 SN-B，S 变成 C，按包裹记就不弹了，员工处理 SN-B 时看不到它的处置说明，后端却把它关了。
     - 同一件重试时身份变了（比如补拍后 SN 变了，原来的 W 变成了 C），照样重新弹。
3. **保存成功后再确认**：保存返回 201（或按 §6.5 判定为成功）后，再按本地记下的 C 的 ID 调 acknowledge（尽力而为，失败不影响结果）。正常情况下后端保存时关掉的就是 C，acknowledge 只是幂等补一下。
4. **多条同时命中的边界**：接口一次只返回一条。符合本件条件的提醒有多条时，后端只关最新的 C，其他的仍是 Active，会在同一运单的下一件保存前弹出。这是现有接口下的已知限制，本期接受。
5. **查询失败**：当作没有提醒，照常保存，和码头收货一致，网络问题不挡收货。精确查询失败、宽查询成功时，W 只显示、不记。
6. 拍照过程中不弹窗，只在保存这一步拦。

## 7. 我的收货统计

数据来自 `GET /api/reports/daily-throughput`，参数如下：
- `warehouseId` = 当前仓库；
- `actor = "U:{session.user.userId}"`：后端的人员 key 就是 `U:{userId}`，Dock 和 Receiving 都会归到这个 key；
- `dateFrom` / `dateTo` 按档位取：今日 = 今天；本周 = 本周一到今天；本月 = 本月 1 号到今天。

| 指标 | 来源 |
|---|---|
| 收货件数 | `summary` 里 `Receiving` 阶段的计数 |
| 码头包裹数 | `summary` 里 `Dock` 阶段的计数 |
| 涉及客户数 | `customers` 里 Receiving 计数大于 0 的个数 |
| 平均件/小时 | 收货件数 ÷ 有收货的小时数 |
| 柱状图 | `trend[].counts.Receiving` |
| 按客户 | `customers[].counts.Receiving`。后端按所有阶段的总数排序，PDA 要按 Receiving 计数重新排序 |
| 最近录入 | `/details`，`stage=Receiving&detailActor=U:{userId}&pageSize=3`；不传 `sortBy` 时后端默认按时间倒序 |

几点说明：
- **件/小时**里的「有收货的小时数」取 `granularity=hour` 时 `trend` 里 Receiving 大于 0 的桶数。本周档的柱状图要按天，所以本周要请求两次：一次按天出图，一次按小时算小时数。
- **码头包裹数包括 PDA 自动新建的包裹**：后端把包裹算在 `ReceivedUser`（操作员）名下。这是预期的，界面上不另外说明。
- 日期边界按服务器时间计算，和手机所在时区可能不同。仓库和服务器同时区时没有影响，不另外处理。
- 后端按小时最多支持 7 天。本月档超过 7 天，所以件/小时要另外按 7 天一段请求小时数据再合并。也可以本月改成只显示件数、不显示件/小时，**实现时按请求次数决定，文档先按「分段请求」写**。
- 本月柱状图按天显示（示意图里画的是按周）。后端没有按周的粒度，PDA 自己按周合并也可以，实现时二选一。
- 首页「今日我的收货」卡片复用今日档的数据。

## 8. 权限（上线前必须配好）

后端按页面权限放行，用手机收货的账号需要这些权限：
- `receiving`：产品匹配、产品候选、配件、保存。`match-and-receive` 要求这个权限。
- `dock-receiving`：建批次、建包裹（`ReceivingEndpoints.cs:24, 75` 只认这个权限）。
- **收货录入要求两个权限都有。** 只有 `receiving` 的账号收已有包裹能成功，但扫到没有包裹记录的运单时，建包裹会 403，而且要等拍完产品照片才发现。所以 `receiving` 和 `dock-receiving` 缺任何一个，首页都不显示「收货录入」磁贴。本期不做「只有 receiving 也能收已有包裹」的分支。
- `reports`：`daily-throughput`。**普通收货员可能没有这个权限。**
  - 登录返回的 `allowedPages` 里已经有页面权限，进页面前就判断，不用等接口返回 403。
- **管理员**：后端对 `Admin` 角色跳过页面权限检查（`PagePermissionHandler.cs:36-38`），但 `allowedPages` 只列明确配置的权限行，管理员账号可能一行都没有。所以登录返回的 `roles` 里有 `Admin` 时，当作拥有全部页面权限，否则管理员会看不到入口。
  - 没有 `reports` 时：「我的收货」显示「没有报表权限，请联系管理员」，首页不显示「今日我的收货」卡片，收货录入照常可用。

## 9. 代码结构（遵循 CLAUDE.md）

```
data/api/ReceivingApiService.kt        // 补充：新方法 items/search（warehouseId + trackingNumberExact，不传 status、不要求日期；
                                       //       现有 searchItems 留给码头查重，不改）、GET/PUT items/{id}、receiving-photos、items/{id}/photos、
                                       //       unit-details/search、product-*、required-accessories、batches/{id}/close
                                       //       不接 open-items/by-tracking（§6.1）
data/api/ReturnOrderApiService.kt      // 新增：match-candidates、match-and-receive
data/api/ReportApiService.kt           // 新增：daily-throughput、details
data/api/InspectionApiService.kt       // 新增：receiving-form
data/api/model/…                       // 对应的 @Serializable DTO。包裹搜索行 ReceivingItemRowDto 现在只有 ID 和运单号，
                                       // 补可空字段 customerId / customerName / rmaNumber / status / receivedDate（码头查重不受影响）；
                                       // ReceivingAlertDto 补 serialNumber / rmaNumber
data/repository/ReceivingEntryRepository.kt   // Flow<NetworkResult<T>>，flowOn(IO)
data/repository/MyStatsRepository.kt
ui/receivingentry/   LabelCaptureScreen / ProductCaptureScreen / ConfirmScreen / PickScreen
                     ReceivingEntryViewModel（整个流程共用一个，按包裹保持状态）+ ReceivingEntryUiState
ui/mystats/          MyStatsScreen + MyStatsViewModel + MyStatsUiState
```

- 相机复用 `ui/dockreceiving` 里的 CameraX、`MlKitBarcodeDecoder`、`ImageEncoder` / `ImageScaling`。
- 导航新增路由 `receiving-entry/{warehouseId}`（内部子页面用嵌套导航，共享同一个 ViewModel）和 `my-stats/{warehouseId}`。
- 用户可见文字走现有的 `AppStrings`，补齐中文、英文、西班牙文三种语言。
- 日志 tag 为 `PDA/<ClassName>`。

## 10. 测试

- 单元测试：
  - 统计换算：件/小时、涉及客户数、7 天分段合并、按客户前 3 + 其他；
  - 退货单自动匹配规则：用网页 `findAutoMatchDetail` 的同一组用例（SN 优先、SKU 精确、UNKNOWN 通配、本件无 SKU 不抢占位行），以及保存后本地标记已用；
  - 条码分类：UPC-A / EAN-13 / EAN-8 / UPC-E 和 SN 的区分；UPC-E 6 / 7 / 8 位都能展开成 UPC-A（用标准样例），8 位校验位不符时丢弃，12 位原样放行；
  - SN 选择：二维码、网址、GS1 串、和 UPC / Tracking 相同的值被排除；AI 给了 SN 时被条码纠正；AI 没给且条码剩多个时留空；
  - 包裹查找：排除作废、O 和 C 都能选中、取最新；面单照片按新建 / 已有包裹选上传地址，C 状态不挂，只吞「照片已满」的 400；
  - 错误体解析：纯字符串和 `{ error }` 两种（码头收货换用同一个函数后原有测试仍通过），500 的提示，产品匹配英文常量、包裹作废 / 不存在的固定开头到中文提示和处理的映射；
  - 客户来源优先级；客户写回决策：数据库无客户就写、已有客户且没主动改就改用数据库的、主动改就覆盖；PUT 后再读发现不一致时改用读到的客户；包裹上有任何单件时禁止改客户（本次保存过直接禁止；没保存过时逐页查，找到一条就停，查询失败或没翻完按禁止）；
  - 旧包裹提示：收货日期超过 30 天时标橙色；
  - 产品确定后发产品资料的 SKU（自动命中和手选都是）；手选产品后的条码保留 / 清除规则；SN 和 UPC / EAN 都没有时不能保存；
  - 带退货单的保存遇到 400 / 409 去掉退货单重试一次，重试仍失败按单件错误处理；
  - 保存结果不确定：有 SN 等 3 秒重试一次，遇到 SN 重复或再次不确定都进核对窗口、不循环；没有 SN 不自动重试；核对时 SN 精确比较；没有 SN 的「重新保存」先重查单件列表、多出单件时再问一次；只在超时那次请求带了退货单时才带同一行重存，退货单相关 409 回到核对窗口；不确定期间不走 §6.3 的去掉退货单重试，结束后恢复；按成功处理后重新取退货单候选，失败时本地标成已用；重试 403 进核对窗口；
  - 改客户：保存前 PUT 之前再查一次包裹单件；
  - 待关批次列表的记录、删除（成功 / 409 / 404）、登录后补关；补关用快照并排除当前批次；
  - 收货提醒：精确查询用包裹数据库里的 Tracking / RMA、带占位值的参数组装；C / W 相同和不同时的弹窗与记录；同一件重试时以同样身份确认过的不再弹、保存成功或换下一件后清空、身份变了重新弹；保存成功后才 acknowledge C、从不 acknowledge W；查询失败和没有提醒分得开；
  - 面单照片同一包裹本次只挂一次；
  - 状况：提交 `name`，超过 32 字符的选项被过滤；
  - 权限：`roles` 含 `Admin` 时视为全部页面；
  - 保存请求体组装：`receivingChannel` / `returnType` 的回退值、`accessoryChecks` 什么时候带。
- 仓库层测试：用 MockWebServer 跑各接口的成功和错误分支，包括 409 和 400 的 `error` 解析；断言提醒精确查询实际发出的 query 参数。
- 手工测试，用手机连测试后端：
  - 码头已收的包裹；
  - 没收过的包裹（自动建包裹）；
  - 手动输入 Tracking；
  - 没有客户的包裹（补选客户）；
  - 产品对不上（补选产品）；
  - 必须确认配件的产品；
  - 命中收货提醒：按 Tracking 命中、按 SN 命中、提醒查询还没返回就点保存、提醒查询失败；同一运单同时有通用提醒和本件 SN 提醒时，保存后只有看过的那条变成 Received，另一条在下一件弹出；
  - 同一运单有通用提醒 G 和针对 SN-B 的提醒 S，收一件**没有 SN** 的货：弹窗同时显示 G 和 S，保存后只有 G 变成 Received，S 仍是 Active，收 SN-B 那件时再弹；
  - 自动命中产品、AI 读到的 SKU 和产品资料不同（比如 `A1-BLK` 和 `A1`）：保存发 `A1`，退货单挂上；
  - 新建包裹时 AI 认错客户：在 ③ 点客户「改」，保存后包裹客户被改掉；
  - 已有包裹没有客户、AI 识别出客户：保存前写回包裹，保存成功；
  - 两台手机同时收同一个没客户的包裹，各自选了不同客户：后保存的一台提示「包裹客户已是 X」，不覆盖；
  - 保存时断网（有 SN）：恢复后自动重试一次，报 SN 重复时弹核对窗口；重试又超时也弹核对窗口，不再自动重试；保存时断网（没有 SN）：直接弹核对窗口；
  - 保存时断网（没有 SN、带了**只有一行**的退货单），其实已经存上：点「重新保存」后后端返回退货单相关 409，回到核对窗口提示「上次很可能已经存上了」，选「已保存」，包裹上只有一件；
  - 保存时断网（没有 SN），原请求在核对窗口打开后才提交：点「重新保存」时发现多出一条单件，提示再选一次，不多存；
  - 同一包裹连扫两次面单：面单照片只挂一次；
  - UPC-E 条码的产品能自动对上；
  - 管理员账号（`allowedPages` 为空）能看到两个入口；
  - 关批时断网后退出登录，重新登录后批次被补关；
  - 同一运单有较早的 Open 包裹和较新的作废包裹：应找到 Open 包裹，不新建；
  - 码头收完并**派发**的包裹（状态 C）：应找到它，不新建；单件挂在原包裹上；面单照片不挂（接口只收 Open），不报错；
  - 已有包裹的面单照片：传到 `receiving-photos` 地址并挂上；新建包裹的面单照片：传到 `dock-receiving-photos` 地址；
  - 产品标签上同时有 SN 条码、P/N 条码和二维码：SN 取 AI 识别的值，被条码纠正大小写或易混字符，不会取成 P/N 或网址；
  - 包裹上已有单件（别人收的，或本次刚收的）：③a 客户标签置灰，提示去网页端改；一个包裹单件超过 100 件、而且混着别的包裹的单件时，也能查到并禁止；
  - 同一包裹有通用提醒 G 和针对 SN-B 的提醒 S：第 1 件没有 SN（弹 G 和 S），第 2 件是 SN-B，应再次弹出 S；
  - 保存超时且带了退货单、有 SN：重试报 SN 重复时直接弹核对窗口，不多存一次；
  - 收货日期超过 30 天的旧包裹：② 标橙色提示，仍然复用；
  - 保存时断网（有 SN），重试报 SN 重复：弹核对窗口，选「是」按成功处理，选「不是」显示重复错误；
  - 确认提醒后保存因配件没确认失败，补选后再保存：不再弹提醒，保存成功后提醒变成 Received；
  - 查包裹请求失败：不自动新建，显示重试；
  - 退出收货录入后本次建的批次已关闭；关批时断网，下次进入后补关成功；
  - 条码命中产品 A、手选产品 B：保存成功，单件上没有那个 UPC，退货单按 B 的 SKU 匹配；
  - 同一包裹连收 2 件，「本次已收」从 1 变 2，换包裹后清零；
  - 新建包裹后重新读包裹详情，确认面单照片挂上了；
  - 两个权限都有的账号（能用）、只有 `receiving` 的账号（看不到入口）；
  - 同一包裹录入重复 SN；
  - 已作废包裹的 Tracking（应自动新建包裹）；
  - 退货单上多条相同 SKU 的占位行，连收多件依次匹配；
  - 扫到的 UPC 对不上、改从列表选产品后保存；
  - 没有 reports 权限的账号。

## 11. 待确认（不阻塞开始实现）

1. 包裹找不到（或只有作废的）时自动建包裹，不让人确认（网页版要人确认）；同一次进入收货录入共用一个新批次（网页版是每个包裹一个批次）。
2. 本月档的件/小时：分段请求，还是不显示。
3. 本月柱状图：按天，还是 PDA 自己按周合并。
4. 收货员账号是否统一开 `reports` 权限。
5. 旧包裹提示的天数：暂定 30 天（PDA 码头收货查重用的是 10 天）。
6. ML Kit 对 UPC-E 实际返回几位：上真机扫一个 UPC-E 条码确认，§6.2 的按长度处理先都兼容。
