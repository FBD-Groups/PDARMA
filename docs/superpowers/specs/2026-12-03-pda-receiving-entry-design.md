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
- 「没识别到，请选」区只在缺的时候出现，用红框标出：
  - **客户**：包裹没有客户时出现。
  - **产品**：产品没有对上，或者对上多个时出现。必须先选客户。
- **状况（Condition）**：单选，一点就选中，可以不选。选项来自初检配置里的 Condition 类型，没有选项时整块不显示，见 §6.4。
- **配件**：只有产品设置了收货必须确认配件时才出现，逐项点「有 / 缺」。
- 底部两个按钮：「保存，换包裹」和「保存，下一件」。缺必填项时两个按钮都置灰，上方提示「选好客户和产品才能保存」。

### ③a 补选客户 / 产品
- 页面顶部是「① 客户 / ② 产品」两个标签，下面是搜索框和列表，选中的一项打 ✓，底部按钮「确定」。
- 客户列表沿用 app 现有的客户缓存 `CustomerDirectory`（`GET /api/customers`）。选定的客户在保存时写回包裹，同一包裹后面的件就不用再选。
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
| ★ 传面单照片（新建包裹用） | `POST /api/dock-receiving-photos` | 返回的 url 放进建包裹请求的 `photoPaths: [url]`（列表） |
| ★ 找 Open 包裹 | `GET /api/receiving-items/search?warehouseId=&trackingNumberExact=&status=O` | 精确运单号 + 只要 Open；返回 `ReceivingItemRow`（含 customerId / rmaNumber / status / receivedDate）。**不用** `open-items/by-tracking`，见 §6.1 |
| 读包裹全量字段 | `GET /api/receiving-items/{id}` | 改客户前用 |
| ★ 建批次 | `POST /api/receiving-batches` | 包裹找不到时用 |
| ★ 关批次 | `POST /api/receiving-batches/{id}/close` | 退出收货录入时关闭本次自动建的批次，见 §6.1 |
| ★ 建包裹 | `POST /api/receiving-items` | `{ receivingBatchId, trackingNumber, carrier }` |
| 包裹面单照片 | `POST /api/receiving-items/{id}/photos` | 面单照片挂到包裹上 |
| 改包裹客户 | `PUT /api/receiving-items/{id}` | `ReceivingItemUpdateRequest`。**全量覆盖**：没带的字段会被清空，必须把读到的 Carrier / Tracking / RMA No. / 工单号 / 托盘号 / Condition / 重量原样带回，只改 `CustomerId` / `CustomerName` |
| ★ 收货提醒 | `GET /api/receiving-alerts/match?trackingNumber=&serialNumber=&rmaNumber=`、acknowledge | 沿用 PDA 已有的 `ResponseBody` 解析写法，规则见 §6.7 |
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
2. 用 `GET /api/receiving-items/search?warehouseId=当前仓库&trackingNumberExact=运单号&status=O` 找包裹。
   - **不用** `open-items/by-tracking`：它不看状态，而且只取最新一条（`ReceivingService.cs:872`）。同一运单如果有一个较早的 Open 包裹和一个较新的作废包裹，它只会返回作废的那个，较早的 Open 包裹就漏了。
   - **有结果**：取 `receivedDate` 最新的那个 Open 包裹，用它的 `receivingItemId`、客户和 RMA No.。
   - **确认没有结果**（请求成功、列表为空）：自动「建批次 + 建包裹」，参照网页抽屉的 `handleCreateNewPackage`。
   - **请求失败或超时**：**不自动新建**，避免重复建包裹。② 的包裹状态显示「查询失败」和「重试」按钮；保存时如果仍然没有包裹，提示先重试。
     - 承运商猜不出就填 `Other`。
     - 建包裹时直接带上识别到的 `customerId` / `customerName`，以及面单照片：先传 `/api/dock-receiving-photos`，再在建包裹请求里带 `photoPaths: [url]`（字段是列表，不是 `photoPath`），和码头收货一样。这样省掉后面的 PUT 和挂照片两次调用。验收时要重新读包裹详情，确认照片 URL 确实挂上了。
     - 来源：拍面单的填 `AI`，手动输入的填 `Manual`。
     - 批次：同一次进入收货录入只建一个批次，后面新建的包裹都挂在它下面，避免每个包裹一个批次、留下一堆打开的批次。网页版是每个包裹一个批次。批次的保存、复用和关闭见第 6 点。
     - 网页版这里要人确认，PDA 按「不打断」原则直接建。
3. 已有包裹的面单照片：先传 `/api/receiving-photos`，再 `POST /api/receiving-items/{id}/photos`（`{ urls }`）挂上。这个接口要求包裹是 Open。手动输入 Tracking 时没有面单照片，跳过。
4. 包裹没有客户时，客户来源按优先级：AI 从面单识别出的客户（非空 id）→ 退货单候选上一致的客户（和网页 `agreedCandidateCustomer` 一样）→ 操作员在 ③a 补选。
5. **「本次已收 N 件」**：只计本次在这个包裹上保存成功的件数，纯本地计数。每保存成功一件加 1，换包裹（回到 ①）清零。
   - 不显示「本包裹一共已收几件」：单件搜索的 `trackingNumber` 是包含匹配（`ReceivingService.cs:1044` 用 `Contains`），会把运单号包含它的其他包裹也算进去；按运单号统计也分不出同一运单号的旧包裹和这次新建的包裹。要准确只能翻页取结果、按 `receivingItemId` 本地计数，本期不为一个数字多做翻页请求。
6. **本次自动建的批次：保存、复用、关闭**
   - 只管**本次收货录入自己建的**批次。查到的已有包裹所在的批次，一律不碰，不参与自动关批。
   - 建批次成功后，批次 ID 存进 ViewModel，同时写进 DataStore，记为「待关批次」（带仓库 ID）。
   - 后面新建包裹都复用这个批次。建包裹返回 409（批次已不是 Open，比如被网页端关了）时，清掉这条记录，新建一个批次再建包裹。
   - 批次建成功、包裹建失败：重试时复用同一个批次 ID，不重新建批次。
   - **退出收货录入时关批**（返回首页、换仓库、退出登录都算），调用 `POST /api/receiving-batches/{id}/close`：
     - 成功，或者返回 409（已经不是 Open）：清掉 DataStore 里的记录；
     - 失败（网络等）：保留记录，不挡退出。
   - **补关**：app 启动、进入收货录入时，如果 DataStore 里有待关批次，先在后台补关一次，规则同上。这样关批失败或 app 被杀掉，下次也能收尾。如果是进入收货录入时补关，补关完成前不复用它，新包裹另建批次。
   - 这和 PDA 码头收货「退出就关批」的做法一致。后端派发要求批次先关闭（`ReceivingService.cs:392`），不关就派发不了。

### 6.2 产品
SN / UPC / SKU 的来源（每拍一张产品类照片就在后台跑一次，结果合并，先到的不被后到的空值覆盖）：
1. **ML Kit 条码**：现有 `MlKitBarcodeDecoder` 只有 `decodeTracking()`，只返回一个像运单号的值，不够用。要新增一个方法，返回照片里**所有条码及其格式**。分类规则：
   - UPC-A / EAN-13 / EAN-8 / UPC-E 格式 → UPC（13 位的当作 EAN）；
   - 其他格式（Code128 / Code39 等）→ 当作 SN 候选，取最长的一个。
2. **`POST /api/analyze`（mode `product`）**：后端已支持，返回 `serial_number`、`upc_code`、`sku`、`condition` 等，网页抽屉也在用。条码没读到的字段用它补。SKU 只能从这里来。
3. 外箱类照片不做产品识别。

匹配：
- 有客户、又有 UPC / EAN / SKU 时，调用 `product-match`，返回 `{ matchedBy, products: [{ productId, sku, productName, upc, ean, models }] }`：
  - 唯一命中：直接用；
  - 0 个或多个：在 ③ 出现产品补选。
- **补选的产品保存时要同时带 `productId` 和 `sku = 选中产品的 sku`**，和网页抽屉一样。后端即使指定了 `productId`，也要求请求里的 UPC / EAN / SKU 能对上某个产品；只带 `productId`、而扫到的 UPC 对不上任何产品时，保存仍会失败。
- **手选产品后的条码处理**：后端先按 UPC / EAN 找产品，条码一个都没命中才查 SKU（`ReceivingProductMatcher.cs:59`）。如果误扫的 UPC 命中了产品 A，员工手选产品 B，旧 UPC 会把候选锁在 A，提交 B 就返回 `NotMatchedError`。所以：
  - 手选的产品**在这次条码匹配的候选里**（`product-match` 返回的 `products` 里有它）：保留扫到的 UPC / EAN。这时条码是对的，只是对上了多个产品。
  - **不在候选里**（条码没命中任何产品，或者命中的是别的产品）：**清掉 UPC / EAN**，只带 `productId` 和 `sku = 选中产品的 sku`。SN 保留。
  - 产品定下来以后（不管是自动命中还是手选），用最终产品的 SKU **重新做退货单匹配**（§6.3）。

### 6.3 退货单
- 用 `match-candidates` 取候选。接口按 Tracking 查已确认或收货中的退货单，最多 20 张，每张带明细行：`sku`、`serialNumber`、`matchStatus`、`matchedReceivingUnitDetailId`。
- 匹配规则**照搬网页 `findAutoMatchDetail`**（`rma-frontend/client/src/lib/returnOrder.ts`），和后端导入用的规则一致：
  - 只看 `matchStatus == "Unmatched"` 的行；
  - 行上有 SN：和本件 SN 比较（去空白、忽略大小写），相等就直接选它；
  - 行上没有 SN：本件没有 SKU 就跳过；SKU 相等（去首尾空白、忽略大小写）的第一行优先，其次是 SKU 为 `UNKNOWN` 的通配行；
  - 都没有：不带 `returnOrderDetailId`，只收货。
- 每保存成功一件，就把用掉的那一行在本地标成已匹配，避免同一包裹的下一件又选中这一行、被 409 拒。
- 如果后端因为匹配校验拒绝（行已被别人用掉等），**自动去掉 `returnOrderDetailId` 再保存一次**，只收货。退货单永远不挡收货，事后在网页端补匹配。
- ② 里「还差 N 件」= 候选退货单上 `Unmatched` 的行数。
- 不在 PDA 上手动选行：选行会打断操作员。

### 6.4 Condition 与其他初检项
- 客户确定后，调用 `receiving-form?customerId=`。返回 `{ conditionTypeCode, types[], values[{ typeCode, id, name, nameZh, … }] }`，从 `values` 里筛出 `typeCode == conditionTypeCode` 的项，作为状况的单选按钮。中文界面显示 `nameZh`，没有就显示 `name`。
- 客户配了自己的选项时，后端只返回客户的选项，所以选项可能为空。**为空就整块不显示。**
- 状况**不是必填**（后端不要求），没选也能保存。
- AI 识别出的 `condition` 只有和某个选项同名时才预选，不自动造新值。
- 其他初检类型 PDA 不显示、不提交，后端 `TryAddUnitAsync` 也不要求必填。

### 6.5 保存
请求体：

```
POST /api/return-orders/match-and-receive
{
  unit: {
    receivingItemId,
    status: "Received",         // 网页抽屉固定传这个；不传后端会存 null
    serialNumber?, upc?, ean?, sku?, productId?,
    condition?,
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
2. 包裹上还没有客户、而这次确定了客户（③a 补选，或者从退货单推断）时，先 `GET` 包裹，再带着全部原字段 `PUT /api/receiving-items/{id}`，只替换客户。不能只发客户字段，否则其他字段会被清空。新建包裹时已经带上客户的，不用这一步。
3. 调用 `match-and-receive`。

**产品 / 外箱分类只在 PDA 本地**，用来计数和显示，后端只存 URL 列表，不存分类。

### 6.6 错误处理（中文提示）

**错误体有两种格式**：大部分接口直接返回一个 JSON 字符串，比如产品匹配、SN 重复、包裹作废、退货单匹配校验；只有照片 URL 校验返回 `{ "error": "…" }`。两种都要解析。

产品匹配的错误文本是**英文常量**（`ReceivingProductMatcher` 里的 `NoCodeError` / `NoCustomerError` / `NotFoundError` / `AmbiguousError` / `NotMatchedError`）。要按这些固定字符串判断该打开哪个补选，显示对应的中文，不能只看 HTTP 状态码。

| 情况 | 提示 / 处理 |
|---|---|
| 409「SN … 已在本包裹录入」 | 原样显示（后端本身是中文），停在 ③ |
| `NoCustomerError` | 「包裹没有客户，请先选客户」，打开客户补选 |
| `NotFoundError` / `NotMatchedError` | 「这个客户的产品资料里没有这个产品，请从列表选；列表里也没有就先去网页端新增」，打开产品补选 |
| `AmbiguousError` | 「对上多个产品，请选一个」，打开产品补选 |
| `NoCodeError` | 「没识别到 UPC / SKU，请从列表选产品」，打开产品补选 |
| 400 配件未确认 | 滚动到配件区，并标红 |
| 退货单匹配被拒 | 不提示，自动去掉退货单再保存一次（见 §6.3） |
| 409 并发 | 「刚被别人更新，请重试」 |
| 包裹已作废（409，查到之后被别人作废） | 按 §6.1 重新查 Open 包裹，没有就新建，然后停在 ③，提示「这个包裹已作废，已换到新包裹，请重新保存」 |
| 401 | 沿用 `SessionManager.expire()`，跳回登录页 |
| 后台查询失败 | 只在 ② 的状态里显示「未找到 / 失败」，保存时再拦 |
| 照片上传失败 | 缩略图上显示重试图标，保存时提示有照片没传上 |

### 6.7 收货提醒（保存前必须确认）

后端保存单件时会自动把匹配到的提醒标成 Received（`ReceivingService.cs:1331` 的 `MarkReceivingAlertReceivedAsync`），不管员工有没有看过。所以数据库里的 Received 不能证明员工看过处置说明，**必须由 PDA 在保存前拦住**。规则和 PDA 现有码头收货的提醒门禁一致（`DockReceivingViewModel.gateOnReceivingAlert`）：

后端两个相关行为（都已对照代码）：
- **查询**（`GetReceivingAlertMatchAsync`，`ReceivingService.cs:1532`）：只返回符合条件的**最新一条**。没传 SN / RMA 时这两个字段不限制，所以只用 Tracking 查，可能查到绑定**别的 SN** 的提醒。
- **保存时自动流转**（`MarkReceivingAlertReceivedAsync`，`:1632`）：从仍是 Active 的提醒里挑符合条件的最新一条标成 Received。传了 SN 时接受「SN 相等或规则不限 SN」，没传时只接受「规则不限 SN」；RMA 同理。

所以不能「先确认、后保存」：同一运单同时有一条通用提醒 G 和一条针对本件 SN 的提醒 S 时，查询返回较新的 S。员工确认后如果先调 acknowledge，S 已关，保存时后端就会挑中 G 标成 Received，员工只看过一条，两条都关了。

规则：
1. **横幅只是预览**：拿到 Tracking 后在后台用 `match?trackingNumber=` 查一次，命中就在 ② 的状态区和 ③ 顶部显示横幅和处置说明。**横幅上没有「知道了」，不调 acknowledge**：这时还不知道本件 SN，查到的可能是别的件的提醒。
2. **保存前确认**：点保存时，用**和后端流转一致的条件**再查一次：`trackingNumber` + 本件 SN + 包裹 RMA No.（有值才传）。
   - 先等查询结束，期间保存按钮显示「检查收货提醒…」，不能重复点。
   - 命中：弹窗显示处置说明，只有「知道了」一个按钮。点了把这条提醒的 ID **记在本地**，继续保存；关掉弹窗不保存。
   - 没命中：直接保存。
3. **保存成功后再确认**：保存返回 201 后，再按本地记下的 ID 调 acknowledge（尽力而为，失败不影响结果）。
   - 正常情况下，后端保存时关掉的就是员工刚看过的那条（同样的条件、同样按最新排序），acknowledge 只是幂等补一下。
   - 包裹没有 RMA No. 时，查询不限 RMA，可能命中限定了 RMA 的规则，而后端流转不会关它。这条员工已经看过，由 acknowledge 关掉。
4. **多条同时命中的边界**：接口一次只返回一条，PDA 拿不到全部。同一件同时命中的其他提醒仍是 Active，会在同一运单的下一件保存前弹出。这是现有接口下的已知限制，本期接受。
5. **查询失败**：当作没有提醒，照常保存，和码头收货一致，网络问题不挡收货。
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
  - 没有 `reports` 时：「我的收货」显示「没有报表权限，请联系管理员」，首页不显示「今日我的收货」卡片，收货录入照常可用。

## 9. 代码结构（遵循 CLAUDE.md）

```
data/api/ReceivingApiService.kt        // 补充：open-items/by-tracking、receiving-photos、items/{id}/photos、PUT items/{id}、product-*、required-accessories
data/api/ReturnOrderApiService.kt      // 新增：match-candidates、match-and-receive
data/api/ReportApiService.kt           // 新增：daily-throughput、details
data/api/InspectionApiService.kt       // 新增：receiving-form
data/api/model/…                       // 对应的 @Serializable DTO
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
  - 条码分类：UPC / EAN 和 SN 的区分；
  - 错误体解析：纯字符串和 `{ error }` 两种，产品匹配英文常量到中文提示和补选的映射；
  - 客户来源优先级；
  - 手选产品后的条码保留 / 清除规则；
  - 待关批次的记录、复用、补关状态机；
  - 收货提醒：本地记确认、保存成功后才 acknowledge 的顺序；
  - 保存请求体组装：`receivingChannel` / `returnType` 的回退值、`accessoryChecks` 什么时候带。
- 仓库层测试：用 MockWebServer 跑各接口的成功和错误分支，包括 409 和 400 的 `error` 解析。
- 手工测试，用手机连测试后端：
  - 码头已收的包裹；
  - 没收过的包裹（自动建包裹）；
  - 手动输入 Tracking；
  - 没有客户的包裹（补选客户）；
  - 产品对不上（补选产品）；
  - 必须确认配件的产品；
  - 命中收货提醒：按 Tracking 命中、按 SN 命中、提醒查询还没返回就点保存、提醒查询失败；同一运单同时有通用提醒和本件 SN 提醒时，保存后只有看过的那条变成 Received，另一条在下一件弹出；
  - 同一运单有较早的 Open 包裹和较新的作废包裹：应找到 Open 包裹，不新建；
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

1. 包裹找不到（或已作废 / 已派发）时自动建包裹，不让人确认（网页版要人确认）；同一次进入收货录入共用一个新批次（网页版是每个包裹一个批次）。
2. 本月档的件/小时：分段请求，还是不显示。
3. 本月柱状图：按天，还是 PDA 自己按周合并。
4. 收货员账号是否统一开 `reports` 权限。
