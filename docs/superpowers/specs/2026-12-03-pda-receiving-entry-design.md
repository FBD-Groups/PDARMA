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
2. **收货从拍照开始。** 找包裹、建包裹、查收货提醒、查退货单这几步都在后台做，不打断操作员。查到查不到都能继续收货。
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

后台步骤失败时只在 ② 底部显示状态，不弹窗，不挡操作员拍照。只有**保存**时才校验必填项。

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
- 底部白色面板显示后台进度：Tracking、包裹（含客户和本包裹已收几件）、退货单、产品。每项是 ✓、识别中或未找到，**只显示，不阻塞**。
- 主按钮「拍好了，去确认（N 张）」。

### ③ 确认保存
- 收货提醒：命中时显示橙色横幅，点「知道了」调用 acknowledge 接口。**不拦保存**。
- 照片：缩略图和「补拍」按钮，补拍回到 ②。
- 「已识别」区只列识别到的项：Tracking、包裹（码头已收 / 新建，第几件）、客户、产品（SKU · 产品名）、SN、退货单（单号 · 第几行）。识别不到的项不显示。
- 「没识别到，请选」区只在缺的时候出现，用红框标出：
  - **客户**：包裹没有客户时出现。
  - **产品**：产品没有对上，或者对上多个时出现。必须先选客户。
- **状况（Condition）**：单选，一点就选中。选项来自初检配置里的 Condition 类型，见 §6.4。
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
| ★ AI 识别面单 | `POST /api/analyze` | mode shipping，返回 tracking / carrier / 客户信息 |
| 找 Open 包裹 | `GET /api/receiving-batches/open-items/by-tracking?trackingNo=&warehouseId=` | 网页抽屉用的就是这个 |
| ★ 建批次 | `POST /api/receiving-batches` | 包裹找不到时用 |
| ★ 建包裹 | `POST /api/receiving-items` | `{ receivingBatchId, trackingNumber, carrier }` |
| 包裹面单照片 | `POST /api/receiving-items/{id}/photos` | 面单照片挂到包裹上 |
| 读包裹 | `GET /api/receiving-items/{id}` | 改客户前先读一次全量字段 |
| 改包裹客户 | `PUT /api/receiving-items/{id}` | `ReceivingItemUpdateRequest`。**全量覆盖**：没带的字段会被清空，必须把读到的 Carrier / Tracking / RMA No. / 工单号 / 托盘号 / Condition / 重量原样带回，只改 `CustomerId` / `CustomerName` |
| ★ 收货提醒 | `GET /api/receiving-alerts/match`、acknowledge | 沿用 PDA 已有的 `ResponseBody` 解析写法 |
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
   - ML Kit 条码优先，再 `/api/analyze`；
   - Tracking 用 `sanitizeTracking` / `shortenFedExTracking` 清洗；
   - 承运商用 `normalizeCarrier`；
   - 客户用 `resolveCustomerFromAnalyze` / `matchCustomerByCodeOrAlias`。
2. 用 `open-items/by-tracking` 找包裹：
   - **找到**：用它的 `receivingItemId` 和客户。
   - **找不到**：自动「建批次 + 建包裹」，和网页抽屉的 `handleCreateNewPackage` 一样。承运商猜不出就填 `Other`。网页版这里要人确认，PDA 按「不打断」原则直接建。
3. 面单照片挂到这个包裹上。手动输入 Tracking 时没有面单照片，这一步跳过。
4. 包裹没有客户时，客户来源按优先级：AI 从面单识别出的客户 → 退货单候选上一致的客户（和网页 `agreedCandidateCustomer` 一样）→ 操作员在 ③a 补选。

### 6.2 产品
- 用 ② 拍到的照片做 ML Kit 条码识别，得到 UPC / EAN / SN。
- 有客户、又有 UPC / EAN / SKU 时，调用 `product-match`：
  - 唯一命中：直接用；
  - 0 个或多个：在 ③ 出现产品补选。
- 补选的产品带 `ProductId` 保存，后端对多个候选的情况接受显式指定的 `ProductId`。

### 6.3 退货单
- 用 `match-candidates` 取候选。接口按 Tracking 查已确认或收货中的退货单，最多 20 张，每张带明细行：`sku`、`serialNumber`、`matchStatus`、`matchedReceivingUnitDetailId`。
- 只看还没匹配的行（`matchedReceivingUnitDetailId` 为空）：
  - 先按 SN 找：行上有 SN 且和本件 SN 相等；
  - 再按 SKU 找：行上没有 SN，且 SKU 和本件 SKU 相等。
  - **结果正好一行**时，自动带上它的 `returnOrderDetailId`。
- ② 里「还差 N 件」= 候选退货单上还没匹配的行数。
- 其他情况，包括 0 条和多条有歧义，都不带，只收货。
- 不在 PDA 上手动选行：选行会打断操作员，有歧义的件在网页端处理。

### 6.4 Condition 与其他初检项
- 客户确定后，调用 `receiving-form?customerId=`，取 `conditionTypeCode` 对应类型的选项，作为状况的单选按钮。
- 其他初检类型 PDA 不显示、不提交，后端 `TryAddUnitAsync` 也不要求必填。

### 6.5 保存
请求体：

```
POST /api/return-orders/match-and-receive
{
  unit: {
    receivingItemId,
    serialNumber?, upc?, ean?, sku?, productId?,
    condition?,
    receivingChannel,           // 用包裹承运商；没有就填 "Other"
    returnType,                 // = 客户名，和网页抽屉一致
    quantity: 1,
    photoPaths: [url...],       // /api/receiving-photos 返回的 url，产品和外箱都放进来
    accessoryChecks?            // 产品要求确认配件时才带
  },
  returnOrderDetailId?
}
```

保存顺序：
1. 照片拍完就在后台上传，保存时等所有上传完成。
2. 如果客户是在 ③a 补选的，或者是从面单 / 退货单推断出来的、包裹上还没有，先 `GET` 包裹，再带着全部原字段 `PUT /api/receiving-items/{id}`，只替换客户。不能只发客户字段，否则其他字段会被清空。
3. 调用 `match-and-receive`。

**产品 / 外箱分类只在 PDA 本地**，用来计数和显示，后端只存 URL 列表，不存分类。

### 6.6 错误处理（中文提示）

| 情况 | 提示 / 处理 |
|---|---|
| 409「SN … 已在本包裹录入」 | 原样显示，停在 ③ |
| 400 产品对不上 / 对上多个 / 没有客户 | 显示后端返回的 `error`，并打开对应的补选 |
| 400 配件未确认 | 滚动到配件区，并标红 |
| 409 并发 | 「退货单刚被别人更新，请重试」 |
| 包裹已作废（409） | 「这个包裹已作废，请换包裹」，回到 ① |
| 401 | 沿用 `SessionManager.expire()`，跳回登录页 |
| 后台查询失败 | 只在 ② 的状态里显示「未找到 / 失败」，保存时再拦 |
| 照片上传失败 | 缩略图上显示重试图标，保存时提示有照片没传上 |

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
| 按客户 | `customers[].counts.Receiving` |
| 最近录入 | `/details`，`stage=Receiving&detailActor=U:{userId}&pageSize=3`；不传 `sortBy` 时后端默认按时间倒序 |

几点说明：
- **件/小时**里的「有收货的小时数」取 `granularity=hour` 时 `trend` 里 Receiving 大于 0 的桶数。
- 后端按小时最多支持 7 天。本月档超过 7 天，所以件/小时要另外按 7 天一段请求小时数据再合并。也可以本月改成只显示件数、不显示件/小时，**实现时按请求次数决定，文档先按「分段请求」写**。
- 本月柱状图按天显示（示意图里画的是按周）。后端没有按周的粒度，PDA 自己按周合并也可以，实现时二选一。
- 首页「今日我的收货」卡片复用今日档的数据。

## 8. 权限（上线前必须配好）

后端按页面权限放行，用手机收货的账号需要这些权限：
- `receiving`：产品匹配、产品候选、配件、保存。`match-and-receive` 要求这个权限。
- `dock-receiving`：建批次、建包裹。现有码头收货已经要求这个权限。
- `reports`：`daily-throughput`。**普通收货员可能没有这个权限。** 没有时，「我的收货」和首页卡片显示「没有报表权限，请联系管理员」，收货录入照常可用。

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
  - 退货单自动匹配规则：只有一条候选时才带；
  - 客户来源优先级；
  - 保存请求体组装：`receivingChannel` / `returnType` 的回退值、`accessoryChecks` 什么时候带。
- 仓库层测试：用 MockWebServer 跑各接口的成功和错误分支，包括 409 和 400 的 `error` 解析。
- 手工测试，用手机连测试后端：
  - 码头已收的包裹；
  - 没收过的包裹（自动建包裹）；
  - 手动输入 Tracking；
  - 没有客户的包裹（补选客户）；
  - 产品对不上（补选产品）；
  - 必须确认配件的产品；
  - 命中收货提醒；
  - 同一包裹连收 2 件；
  - 同一包裹录入重复 SN；
  - 没有 reports 权限的账号。

## 11. 待确认（不阻塞开始实现）

1. 包裹找不到时自动建包裹，不让人确认（网页版要人确认）。
2. 本月档的件/小时：分段请求，还是不显示。
3. 本月柱状图：按天，还是 PDA 自己按周合并。
4. 收货员账号是否统一开 `reports` 权限。
