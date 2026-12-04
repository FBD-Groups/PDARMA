# 设置页：产品收货固定客户 + 语言（PDA）— 设计文档

- 日期：2026-12-04
- 状态：已与用户确认（2026-12-04）。
- 约束：只用现有后端接口，不改后端。
- 相关：[产品收货设计](2026-12-03-pda-receiving-entry-design.md)，下称「收货设计」。

## 1. 目标

1. 首页加「设置」入口。
2. 设置里可以给「产品收货」指定一个**固定客户**，默认是「全部（自动识别）」。指定后，这台 PDA 上的产品收货都收这个客户的货，不再识别客户。固定客户要在产品收货页面显眼的位置显示。
3. 设置里可以选语言。

## 2. 入口与设置页

### 2.1 入口
- 首页顶栏的退出按钮左边加一个齿轮图标（`Icons.Default.Settings`），点击后打开新路由 `settings`。
- 登录页现有的语言切换保留，因为登录前也要能切换语言。

### 2.2 设置页 `ui/settings/`
- 用 `PdaTopBar` 做顶栏，标题「设置」，带返回。
- **产品收货客户**：一行显示当前值，「全部（自动识别）」或客户名（带客户代码）。
  - 点这一行打开客户选择，用全屏对话框或底部弹层：
    - 顶部是搜索框，按名称和代码模糊匹配，忽略大小写；
    - 列表第一行固定是「全部（自动识别）」，下面是 `CustomerDirectory.customers`（在用客户），当前选中的打勾。
  - 列表为空时会触发 `CustomerDirectory` 加载：
    - 加载中显示转圈；
    - 失败时显示「客户列表加载失败」和「重试」。
  - 选中后马上保存，然后关闭弹层。
- **语言**：中文 / English / Español 三个单选，复用 `AppLanguage` 和 `UserPreferences.setAppLanguage`，选中立即生效（MainActivity 已经监听 `appLanguage`）。
- 底部小字说明：「固定客户只影响产品收货。设好后一直有效，回到这里改成『全部』才恢复自动识别。」

### 2.3 存储
- 在 `UserPreferences` 里加 `fixedCustomer: Flow<CustomerRef?>`、`setFixedCustomer(CustomerRef?)`，传 null 表示「全部」。
- DataStore 存两个 key，`fixed_customer_id`（Int）和 `fixed_customer_name`（String）；两个都有才算有固定客户。
- 存在设备上：重启 app、退出登录、换人登录都**不清空**，只能在设置里手动改。
- 不随仓库区分：客户 ID 是全局的。

## 3. 产品收货的变化（只在设了固定客户 A 时生效）

「全部」时完全按收货设计的现有逻辑走。

### 3.1 显眼提示
- ①、②、③、③a 每一屏的顶栏右侧（版本号左边）都有一个醒目的标签：`tertiaryContainer` 底色圆角、锁形图标 + 粗体客户名，读屏念「固定客户：A」。不另占一行，给相机多留空间（2026-12-04 按用户要求从顶栏下的通栏色条改过来）。
- 色条只显示，不能点；要改客户只能回首页进设置。

### 3.2 进入时读取
- `ReceivingEntryViewModel` 在 init 时从 `UserPreferences.fixedCustomer.first()` 读一次，本次进入期间保持不变。设置要从首页进，改了以后重新进入产品收货才生效。
- 读取完成之前不处理面单：读取很快。实现时可以在读完前让 ① 的快门和手动输入不可用，也可以让 `startPackage` 先等读取完成。

### 3.3 客户来源
- 加一个 `CustomerSource.Fixed`。
- 面单识别（`LabelRecognition`）照常取 Tracking 和承运商。**识别出的客户忽略**，不参与 `resolveInitialCustomer`。
- 退货单候选推出来的客户也不用。

### 3.4 包裹的几种情况（`PackageResolver` / ViewModel）
| 查到的包裹 | 处理 |
|---|---|
| 没有包裹，自动新建 | 建包裹请求直接带 A 的 `customerId` / `customerName`。客户 = A（Fixed）。 |
| 包裹没有客户 | 客户 = A（Fixed）。保存时按现有写回流程把 A 写到包裹上（`decideWriteBack` 返回 `Write`）。 |
| 包裹客户就是 A | 客户 = A，正常收。 |
| 包裹客户是 B（≠ A） | 弹「客户不一致」确认，见 3.5。 |

### 3.5 客户不一致确认
- 查到包裹、发现客户是 B 时，弹一个 `EntryDialog.FixedCustomerMismatch(packageCustomer = B, fixed = A)`，不能点外面关掉。文字：
  > 这个包裹在系统里是 **B** 的，当前固定客户是 **A**。这是 A 的货吗？
  > [是，改成 A]　[不是，不收]
- **点「是，改成 A」**：
  - 先查这个包裹有没有单件，用 `PackageUnits.presence`，参数同 `SaveCoordinator` 里客户变更前的检查。
    - **没有单件**：客户 = A，并标记为员工主动改（`customerChangedByOperator = true`）。保存时走现有流程：写回 A，写完再读一次，保存前再查一次单件，被别人抢先存了一件就按现有的 `CustomerChangeBlocked` 处理。
    - **有单件，或查询失败**：提示「这个包裹已有收货单件，客户改不了，请到网页端处理」（查询失败提示「查询包裹单件失败，已退回，请重新扫面单」），然后按「不收」处理。
    - 保存时被别人抢先存了一件（`CustomerChangeBlocked`）：提示「这个包裹刚有人收了单件，客户改不了，这件没保存，已退回第一步；请到网页端处理」，按「不收」处理。
- **点「不是，不收」**：放弃这个包裹，回到 ①，等同于「换包裹」：清掉面单状态和本包裹的上下文；查包裹时员工可能已经在 ② 拍了产品，这些照片一起丢掉（还没保存过）。本次自动建的批次不受影响。
- 弹窗显示期间 ② 的快门不可用，不能在确认之前拍产品。
- 同一个包裹确认过「是」之后，本次收货里不再问（比如点「下一件」存完回到 ② 时）。
- 「是」只对确认的那个包裹（`receivingItemId`）算数：保存时发现包裹作废、换到新包裹，要按新包裹的客户重新判断——没有客户或是 A 就直接用 A，是 B 就再问一次。
- 保存时读到包裹客户变成了 B（客户冲突）也弹这个确认，弹窗开着时不能保存；客户、照片和已经选好的产品都保留，点「是」之后照常保存。
- 固定客户下，② 和 ③ 在还没定客户时（包裹查询中、等员工确认）只显示中性的「等待包裹…」，不提示员工去选客户。

### 3.6 ③ 与 ③a
- ③ 的客户行显示 A，不能改（和包裹客户锁定时一样）；包裹还没查到时显示「等待包裹…」，保存条件里也不提「选客户」，只提产品。
- ③a 补选时隐藏客户页签，只剩产品页签。产品匹配和补选都按 A 进行，现有逻辑已经按当前客户匹配。
- 保存缺客户（`NoCustomer`）在固定客户下不会出现。万一出现，提示服务器错误，不打开客户页签。

### 3.7 不变的
- Dock 收货、收货明细、我的收货都不受影响。
- 收货提醒、退货单匹配和保存的不确定处理都照旧。退货单候选仍按包裹 Tracking / SN 查，客户用 A。
- 固定客户时，退货单候选只保留客户为 A 或没有客户的：别的客户的候选在自动匹配和显示之前就去掉（自动匹配不看客户，后端也不查，不能把 B 的退货单行挂到按 A 收的单件上）。

## 4. 文案（zh / en / es，放在 AppStrings）
- 设置：
  - `settings_title` 设置 / Settings / Ajustes
  - `settings_fixedCustomer` 产品收货客户
  - `settings_customerAll` 全部（自动识别）
  - `settings_searchCustomer` 搜索客户
  - `settings_customerLoadFailed` 客户列表加载失败
  - `settings_language` 语言
  - `settings_fixedCustomerNote` 上面 2.2 的底部说明
- 首页：`home_settings` 设置（齿轮的 contentDescription）。
- 产品收货：
  - `rcv_fixedCustomerBanner(name)` 固定客户：%s
  - `rcv_fixedMismatchTitle` 客户不一致
  - `rcv_fixedMismatchBody(pkg, fixed)`
  - `rcv_fixedMismatchYes(fixed)` 是，改成 %s
  - `rcv_fixedMismatchNo` 不是，不收
  - `rcv_fixedCustomerLocked` 这个包裹已有收货单件，客户改不了，请到网页端处理
- 西语、英语照中文意思翻译。`AppStringsParityTest` 要通过。

## 5. 测试
- **`SettingsViewModel`**：
  - 显示当前固定客户和语言；
  - 选客户后保存，选「全部」后清空；
  - 搜索按名称、代码过滤，忽略大小写；
  - 客户列表加载失败后可以重试；
  - 切换语言会保存。
- **`UserPreferences` 假实现**：所有实现 `UserPreferences` 的测试假类，例如 `HomeTestPrefs`，都要补上新成员。
- **产品收货（`EntryHarness` 加一个固定客户参数）**：
  - 没有包裹：新建请求带 A，客户来源是 Fixed；
  - 包裹没有客户：客户是 A；保存时 PUT 写回 A；
  - 包裹是 A：不弹窗；
  - 包裹是 B：弹窗；
    - 点「是」且没有单件 → 客户 A，operatorChanged，保存时写回 A；
    - 点「是」但有单件 → 提示 locked，回到 ①；
    - 点「否」→ 回到 ①，状态清空；
  - 面单 AI 识别出别的客户时被忽略；
  - ③a 不提供客户页签；
  - 「全部」时行为和现在一样，现有测试全部通过。

## 6. 实现顺序
1. `UserPreferences` 加 fixedCustomer，并改所有假实现。
2. AppStrings 补新文案。
3. 设置页：ViewModel、Screen、路由、首页齿轮。
4. 产品收货：读固定客户、客户来源、建包裹带客户、不一致弹窗、色条、③a 隐藏客户页签。
5. 补测试，跑全量测试、`assembleDebug`、lint。
