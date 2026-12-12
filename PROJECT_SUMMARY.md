# Cines 项目总结

> 生成日期：2026-12-06
> 分支：`freebuff/370140a119ebd08229e47afd`
> 版本：`cines 1.0.0`（NeoForge 21.1.267 / Minecraft 1.21.1 / Java 21）

## 1. 项目定位

Cines 是一个 Minecraft NeoForge 模组，在游戏里做城市道路规划与交通导航：

- 像 Cities: Skylines 一样按住右键拖出带宽度、可弯曲的道路；
- 端点自动吸附、自动拆分成路口节点；
- 每条道路有宽度、颜色、曲率、行驶方向（单向 / 双向）和“可变道”属性；
- 世界里的道路节点可以放 POI，并支持沿真实道路曲线寻路的导航；
- 内置独立线程的交通模拟：道路上会自己跑车，跟车、路口让行、到路口选路，车辆位置实时同步到客户端渲染；
- 三条以上道路交汇的路口自动有红绿灯，车流按信号停走。

包名 `com.gy.cines`，Mod ID `cines`，仅客户端渲染 + 服务端权威编辑。

## 2. 技术栈

| 项目 | 内容 |
| --- | --- |
| 加载器 | NeoForge 21.1.267（neomoddev 2.0.148） |
| Minecraft | 1.21.1（Parchment 2024.11.17 映射） |
| Java | 21 |
| UI | LDLib2（`curse.maven:ldlib-626676`）+ taffy / yoga 布局 |
| 渲染 | 原版 `VertexConsumer` / `RenderType.DEBUG_QUADS`，Veil 已引入依赖但当前道路渲染未使用 |
| 构建 | Gradle（`gradlew`），依赖通过 CurseMaven / BlameJared / 本地 `local-maven` |

## 3. 已实现功能

### 3.1 道路编辑

- **单条拖拽**：手持道路管理器，按住右键拖到目标位置，松开后生成道路；拖动中有白色预览。
- **批量 / 车道**：右键 + 左键同时按住拖动，一次生成两侧各 `laneCount` 条平行车道（每侧最多 **8** 条，带中间线时一共 17 条），可开关中间线（奇数 / 偶数车道）。
  车道之间的间距等于当前道路宽度（`BatchRoadPlacement.laneSpacing()`），宽车道并排时正好边缘相接，
  不会再像固定 2 格时代那样整组叠在一起。
- **曲线**：拖动生成二次贝塞尔曲线，斜拖自动平滑拐弯；按 `B` 切换向左 / 向右弯。一次拖动只生成**一条**线段（节点尽量少），只有超过 256 格（`RoadUtil.MAX_SEGMENT_LENGTH`）才会自动切成多段。
- **吸附与分叉**：端点优先吸附到已有节点，否则吸附到已有道路中线上；服务端在端点落到旧路中间时把旧路拆成两段，形成真正的 T 字路口。
- **曲线编辑器**：手持曲线编辑器右键对准道路拖动，只改控制点、两端节点不动。
- **道路删除器**：左 / 右键点中道路即删除。
- **属性面板**：左键点道路打开，可改宽度、ARGB 颜色、曲率、行驶方向（双向 / 单向）、是否可变道，并可删除。
- **编辑器设置（G）**：新建道路的默认宽度、默认颜色、每侧车道数、中间线开关、默认行驶方向、默认可变道；设置由服务端保存并同步，重登仍保留。

默认值：宽度 3.0 格，颜色 `0xFFB0B0B0`，每侧 1 条车道，带中间线，双向、可变道。

### 3.2 行驶方向与变道

- `LineSegment` 增加 `Direction { TWO_WAY, ONE_WAY }`：单向只允许 `start -> end`。
- 单向道路在寻路图中只加正向边，导航不会逆行。
- `laneChange` 控制该车道能否变道；只有两条路都允许、走向夹角小于 20°、端点距离在允许范围内时才连变道边（`PathGraph`）。
- **变道距离跟随道路宽度**：阈值为两条路半宽之和 + 1 格余量（默认 2 格宽的两条路仍是原来 3 格），所以 7 格宽的大车道并排（中心相距 7 格）也能变道；空间分桶边长也按最宽车道自动放大。
  批量放出的车道间距本身就等于宽度，因此并排车道正好落在阈值内，宽车道不会出现 “看着并排却连不上变道边” 的情况。
- 刻意不把“双向道路两侧各自画出的反向车道”当成同向，避免横穿对向车流。
- 变道只发生在道路分段端点（默认每 8 格一段），不能在段中间换道。

### 3.3 单向道路箭头

- 单向道路在路面上叠加指向 `start -> end` 的箭头，沿曲线每隔约 6 格一个，箭杆和头部跟随弯道，大小随道路宽度缩放。
- 箭头颜色按路面颜色亮度选择：深色路面用白色箭头，浅色路面用黑色箭头，保证在路面上看得清。
- 双向道路按“两条单向车道”处理：左右半幅各画一组箭头，分别指向 `start -> end` 和 `end -> start`，中间再补一条沿曲线的虚线中线（长度 / 间隔各 1.6 格）。
- 配色规则（`arrowColor`，包内可见）由本地回归测试 `ArrowStyleTest` 覆盖，不需要启动客户端。

### 3.4 POI

- POI 工具右键把 POI 放到最近的道路节点（3 格内），节点上已有 POI 则打开编辑。
- POI 属性：名称、颜色、类型（住宅 / 办公 / 工厂 / 其它 / 定位点）、是否可导航，以及**预计居住人数**（`residents`，只对住宅有意义，默认 4，上限 64）。
- 居住人数在 POI 界面里可改；老存档没有这个字段时，住宅按默认 4 人读入、其它类型 0。
- 世界里的 POI 图标上方会显示**名称和人数**：住宅显示居住人数，其它 POI 显示当前停在里面的人数（服务端随交通快照下发，见 3.7）。
- 节点被移除（线段删除或移动）后，服务端会清理孤儿 POI 并广播；读档时静默清理。
- 无节点的残留 POI 仍可用视线直接点中图标（`PoiPlacement.pickPoi`）打开删除。

### 3.5 导航

- 按 `N` 打开 POI 导航列表（不需要手持物品），选择可导航 POI 后开始导航。
- `DijkstraPathfinder` 在 `PathGraph` 上求最短路线，边权为曲线真实长度。
- 路线沿每条贝塞尔曲线采样，弯道不会切角；起点每 tick 接上玩家实时位置。
- **导航精确到车道**：路线按车道中心线绘制（双向路左右各半幅、单向路按宽度取车道），不再只画道路中心线。
- **路口按停止线转弯**：进/出路口的两段车道线各自停在停止线上，中间用二次贝塞尔连接（与车辆实际行驶的同一条弧，见下条），不再一路画到路口中心再折回来。
- **导航带不做斜接**：路线带子逐段画四边形，避免接近 180° 的折返把顶点推出去变成大尖刺；车辆过弯时位置沿转弯曲线推进，走完才挂到新车道上；转弯弧与路口里画的走向箭头用同一条二次贝塞尔（控制点取两条车道中心线的交点），车到停止线才开始拐、弧线终点落在**路口出口**（下一条车道起点往里 1.2 格），走过弧线后再挂到出口车道；转弯前 12 格开始降速。
- **按路口走向表穿过路口**：到路口时读 `Junction.laneLinks`（进口车道 → 出口车道），用三次贝塞尔连接两条车道，弧线切线分别沿驶入 / 驶出方向；没配置走向表时按当前车道号顺延。
- 世界内用亮青色高亮带子绘制路线，HUD 显示目标名称与沿道路的剩余距离；靠近 POI 4 格内自动结束。

### 3.6 渲染

- **不画路面**：道路只画标线，地面保持原样（草 / 石头都能看见），所以路看起来是“画”在地上的。
- **两侧边线**：每条路的左右边缘各一条白色实线（离边缘 0.045 格，`EDGE_LINE_HALF_WIDTH = 0.045`），比原来更细。
- **车道内侧三角**：每个车道在内侧边线上画一串指向车道中心的小三角形，间隔约 1 格；三车道时中间车道两侧都有，指向各自的车道中心。
- **车道中心虚线**：每条车道中心一条白色细虚线（实 1.2 / 空 1.2 格，半宽 0.022，约为边线一半），双向路的中线稍粗一点（半宽 0.04）作为分隔。
- 所有标线统一用白色（`ROAD_INK = 0xFFFFFFFF`），不再按路面亮度反色；边线 / 虚线都贴地 0.015 格，弯道用 16 段采样，长直线不会因为采样点稀疏而断续。
- 节点圆点 + 外环，只在手持任意 Cines 编辑物品时显示。
- POI 画成朝向相机的圆形徽标：圆底 + 描边 + 按类型画的小图案（房子 / 写字楼 / 工厂 / 菱形“其它” / 定位针），不看名字也能分出是什么 POI。
- 拖拽预览、曲线编辑器预览用白色显示。
- 超过 256 格的道路 / POI 不渲染；渲染数据来自 `ClientDataCache`，每帧不重新构建道路列表。
- 编辑器设置（G）里现在是三个只影响客户端的显示开关：**显示道路**（边线 / 中线 / 三角 / 路口边框 / 路口走向标）、**路口附属物**（信号灯 / 人行道 / 路口内箭头；停止线算道路标线，跟着“显示道路”走）、**显示交通**（`ClientDisplaySettings`），点了立即生效，并写入 `config/cines-client.json`，下次进游戏还是上次的选择。
- **行驶轨迹（调试）**：G 面板里的“显示行驶轨迹（调试）”打开后，每辆车身后画最近 3 秒的浅蓝折线，车前方再画一条绿色的“预计路径”（当前车道剩余 + 路线里的后续车道，每 1.6 格一点，最多 7 点、约 10 格），橙色“前车探测线”沿预计路径取前 4.5 格（转弯时是弯的）；用来判断漂移 / 抽搐发生在哪一段，同样写进 `config/cines-client.json`。
- **路口**：只要一个节点上有 3 个以上互不相同的来向（包括“一条路从中间穿过”和“两条长路交叉”的情况，见 `RoadJunctions`），就画一个**白色矩形边框**——按各来向的道路宽度算半边长（不同宽度的道路按各自臂宽取最大），四边 0.06 格粗，抬高 0.02 格。
- 路口形状每帧从道路列表重建并缓存（`roadSignature` 里带了数量、id、宽度、车道数、起点 / 终点 / 曲线，**以及停止线距离、车道宽、单双向、能否变道**），所以新建 / 删除道路、改停止线距离之后，路口边框、停止线和走向标都会立刻重算；停止线画在来向车道上，按 0.5 格曲线采样往回退该路的 `stopDistance`，弯道上的停止线也是斜的、贴着路走（“节点在路中间”的 T 字路口同样适用）。
- 路口附属物（可以按路口单独配置，见 3.12）：每个来向一条**人行道**（斑马线，条纹沿行车方向排、默认关，宽度可配 0.5~6 格）、路口里按**车道 → 车道**画的走向弧线（每条进口车道只连它被允许到达的出口车道，不画掉头，可在“走向配置”矩阵里逐格开关）；信号灯 / 人行道属于“路口附属物”开关；停止线、走向标属于“显示道路”开关（停止线是道路标线，不放信号灯的路口也有）。
- 停止线离路口中心的距离由**每条路自己**的 `stopDistance` 决定（道路属性面板里可改，默认 2 格，0.5~12），路口半径取各来向里最大的那个；车辆也停在这个距离上，所以线和车永远对得上。停止线本身按车道画成一排短线段（每条进口车道一段，居中在自己的车道里），弯道上的车道长度也吸附到这条停止线上。
- 车辆由服务端模拟后按维度下发（`TrafficStatePayload`，约 6.7Hz），客户端用 `ClientTrafficCache` 存快照，每辆车画成按行驶方向旋转的小盒子，颜色由车辆 UUID 决定。

### 3.7 交通车辆

- **只有居民会出门**：不再随机生成车辆；没有住宅 POI 就没有车。
- **居民模型**：住宅 POI 的“预计居住人数”决定这栋房子有几个居民。每个居民都有稳定的住址、**固定工作地点**（优先办公 / 工厂，其次其它 POI）和**常驻兴趣 POI**；分配只由（住宅 ID、第几个居民）决定，所以同一份存档重启后还是同一套，不需要额外存居民表。
- **行程**：居民出门时先开车去上班（约 70%）或去兴趣 POI，到站后上班停约 10 秒（`WORK_DWELL_STEPS` = 200 步）、兴趣点停约 5 秒；如果这趟是去上班、且他/她有兴趣 POI，有 30% 概率顺路去一趟，最后**一定开回家**。到家后居民“进屋”、车辆消失，这个居民才可以再次出门——所以不会出现“进了办公楼就再也不出来”的情况。
- 同一时刻在路上的居民数受密度配置、路网规模、居民总数限制（取最小值）。
- **停进 POI 的车不渲染**：到站后车“停进”POI（上班停约 10 秒、兴趣点约 5 秒），这段时间不画车，只算作该 POI 里的人数；停够时间再从 POI 开出来继续走。
- 没有住宅 POI 的维度（例如还没放 POI 的存档）不会有车。
- 每维度最多 96 辆车；生成时和已有车辆保持 4 格以上间距。
- **早晚高峰**：目标车辆数按游戏内时间缩放——早上 7~9 点、傍晚 17~19 点是 1.5 倍，深夜 22~5 点只有 0.3 倍；居民出门的目的地也随时间偏——早上更偏上班，傍晚以后更偏去兴趣点。
- **跟车**：同一条路、同一方向上前车小于 8 格开始减速，小于 3.6 格停住；每一步还会按实际世界坐标再做一次“最小车距”修正，分段端点 / 路口 / 并线处前后车属于不同车道对象时也不会叠在一起。下一条车道入口被占时，车会停在线后 3.6 格等，而不是挤在节点上。
- 车长 1.7 ~ 2.6 格，所以 3.6 格中心距能保证前后保险杠之间仍有余量，排队时不会穿模。
- **路口让行**：快到终点时如果路口里已经有别的车，按车辆 UUID 排优先级，只有优先级低的一辆等待，避免两车面对面死等。
- **随机游走**：没有目的地时，到终点在路口的出边里挑走向最接近的一条，不原地掉头；单向道路走到断头就消失，双向道路到断头才掉头（停顿 8 步）。
- 道路数据一改，路网重建：同一条线段上的车按线段 ID 保留，路线按线段 ID 重新映射；映射不上就改成随机游走，被删掉的路上的车立即移除。
- **一条车道只跑一个方向**：双向道路在路网里被拆成两条单向车道（各占半幅、方向相反），单向道路只有一条居中车道；所以不会出现两个方向的车挤在同一条车道里。
- **三种车型**：轿车 / 面包车 / 货车，按车辆 UUID 决定（客户端和服务端算出来一致）；货车更长更高更慢，轿车最快。
- 每辆车有一个巡航速度（按车型 5 ~ 12 格/秒）；快到路口时按转向角度限速（缓弯 8、直角 / 急弯 5），不会全速拐直角。
- 客户端渲染：车身由车身、深色玻璃驾驶舱、车顶、四个轮子拼成（轿车约 1.7 × 0.85 格，货车更长更高），贴在路面上方 0.05 格；所有面正反都提交，绕序不会导致缺面。
- 车灯：车头两盏暖白灯常亮，减速 / 停车时车尾两盏红灯，方向一眼能看出来。
- 客户端对车辆做**两点插值**：服务端每 200ms 发一次位置，收到新位置后从“当前显示位置”匀速走到新位置，一个更新周期内走完，所以车是连续移动而不是一跳一跳；朝向也按最短弧插值。
- **靠右行驶**：双向道路上车辆按行驶方向横向偏移 `宽度 × 0.25` 格，两个方向各占一侧，迎面不会叠在中线上。
- `/cines traffic` 可以查看模拟是否在跑以及当前车辆数。

### 3.8 路口信号灯

- **红绿灯属于路口数据**：路口的持久化记录是 `Junction`（位置 + 停止线 / 人行道 / 走向标这些附属物 + 可选的红绿灯 `SignalConfig`）；不再是单独的 `signals` 表，也不再按坐标字符串单独存灯。
- **不再自动生成**：路口默认没有红绿灯；用**路口配置器**右键路口才会在这个路口添加一盏灯（`Junction.hasSignal()` 为真才画灯）。
- 来向按 90° 分 4 组，对向（差 180°）同组：0、2 组绿 10 秒 → 黄 2 秒 → 1、3 组绿 10 秒 → 黄 2 秒，24 秒一轮。相位偏移由路口坐标哈希得到，相邻路口不会同时变灯；配置里的相位偏移可以再手动错开。
- 服务端 `TrafficEngine` 用同一份配置：红灯时在离路口 `stopDistance` 的停车线前减速停住；黄灯时离停车线还有 3 格以上也停，已经贴近的直接通过；绿灯放行。车距 8 格内才开始按信号减速，不会整条路提前刹车。
- 客户端用服务端随车辆快照发下来的模拟时钟算灯色，所以看到的灯和车的停走一致。
- 渲染：每个来向在路口右侧立一根**真实的信号灯**——灯杆 + 灯头 + 红黄绿三个灯，灯头正对来车方向，当前灯色亮、另外两个变暗；灯杆立在**路肩外 + 停止线后面**（横向 `max(1.6, 半宽+0.85)`、纵向 `停止线距离+0.8`），不会立在车道里被车穿过；用几何体拼出来，俯视 / 侧视都能看清。
- 每个来向还会在车辆真正停下的位置画一条停止线，按进口车道一段一段画（双向路两侧都有），出口车道不画；弯道上的停止线沿曲线往回退，不会横切弯道。
- 绿灯 / 黄灯时长默认值在服务端配置里（`traffic.signalGreenSeconds` / `traffic.signalYellowSeconds`），每个路口也可以单独覆盖；客户端通过同步包拿到同样的值，所以看到的灯和车辆停走始终一致。
- **每个路口可以单独配置**（见 3.12）：用路口配置器右键路口放灯 / 改配置，存进存档并同步给所有玩家；没放灯的路口就是普通让行路口。

### 3.12 路口数据（Junction）与红绿灯配置

- 数据结构：`Junction`（`data/Junction.java`）以路口位置（厘米量化后的坐标）为 key 存在 `cines_data` 的 `junctions` 列表里，字段为：位置、UUID、是否画路口走向标、是否画人行道、人行道宽度、可选的 `SignalConfig`、走向表 `laneLinks`；停止线距离不在这里，而属于每条路（`LineSegment.stopDistance`）。
- 走向表 `laneLinks` 是 `"来向下标:车道>来向下标:车道"` 的字符串列表（如 `0:0>1:1`），空表 = 所有“一个来向到另一个来向”的组合都允许；单条路口最多 256 项，非法 / 重复项读取时会被清洗。配置方法有两种：①世界里划线（推荐）—— 手持路口配置器靠近路口，**先**左键点一条**进口车道**的车道口（停止线上、驶向路口的那个点，选中后显示橙色角标），**再**左键点另一条路的**出口车道**口（驶离路口的那个点，显示蓝色角标），就连上一条“进口车道 → 出口车道”的走向线，选中状态会实时画出预览弧线；再点同一个车道口取消选择；滚动鼠标滚轮可直接调这个来向的停止线距离（±0.5 格，同一来向的所有并行车道一起改，避免批量建路时只改到其中一条）。②路口属性面板点“走向配置” → 弹出车道矩阵（行 = 进口车道、列 = 出口车道，最多各 8 个），点格子切换 ● / ·，保存时若还有被关掉的组合就存具体表，全允许则存空表。
- 每条车道都分“进口 / 出口”两个口：双向路的两半幅、单行道的端点在路口处分别判断，所以同一方向的多条车道各自有独立的选中点和走向，不再是“一个方向一条”。世界内划线只允许“进口 → 出口”，不会出现两条出口车道互连的箭头。
- 走向弧线和停止线都按这张表 / 每条路自己的 `stopDistance` 画：停止线按车道一段一段画在**进口车道**里（双向路两侧各有一排，出口车道不画），弧线从进口车道中心走到出口车道中心。
- 手持路口配置器时左键不再破坏方块（物品 `canAttackBlock` 返回 false + `PlayerInteractEvent.LeftClickBlock` 取消），只会用来点车道口。
- **没有节点的交叉路口也能配**：两条长线十字交叉、路口不在任何道路端点上时，配置器按路口中心拾取（4 格内），服务端校验也接受“路口中心”这个 key（`RoadJunctions.find` 算出来的坐标）。这种路口在路网里没有 node、车辆不在这里转弯，但人行道 / 停止线 / 走向标 / 红绿灯都能配；红绿灯照样生效——引擎按车道预计算车辆经过路口中心的位置，红灯时在它前面停。
- `SignalConfig` 只保留红绿灯本身的参数：绿灯秒、黄灯秒、相位偏移秒、横向偏移、纵向偏移、杆高、两组相位是否互换。
- 放置 / 编辑：创造模式物品栏里的**路口配置器**右键路口 → 这个路口还没有灯就显示“添加红绿灯”，已经有灯就显示灯的参数和“移除红绿灯”；关闭界面只提交附属物，点“添加 / 移除 / 保存”才写红绿灯。
- 按钮：保存、恢复默认（附属物回到默认值）、删除路口数据（整条路口记录删掉，包括灯）、关闭。
- 相位：绿灯 2~60 秒、黄灯 1~10 秒、相位偏移 -60~+60 秒（让相邻路口错开变灯）、“两组相位互换”把南北 / 东西对调。
- 位置：横向偏移 -16~+16 格（沿来向右手边）、纵向偏移 -8~+8 格（正 = 往等车的车流一侧挪）、杆高 1~8 格。
- 路口附属物：路口内走向标开 / 关、人行道开 / 关、人行道宽度 0.5~6 格（沿行车方向）；停止线距离在道路属性面板里按路单独设（0.5~12 格，车辆也停在这里），也可以手持路口配置器在世界里对准某个来向滚轮微调；该行排在限速下方、行驶方向上方，改完点保存生效。
- 服务端交通模拟和客户端渲染读同一份 `Junction`，灯色 / 灯位 / 停止线 / 斑马线和车辆停走始终一致；新建道路后客户端按道路签名重建路口形状，走向标与边框立即更新。
- 老存档没有 `junctions` 字段：先把旧的 `signals` 列表升级成“只有灯、附属物全默认”的路口记录；两者都没有时视为所有路口都没有灯。

### 3.9 交通配置

服务端配置在 `serverconfig/cines-server.toml`（跟着存档走，`/reload` 或改完下一 tick 生效）：

| 配置项 | 默认 | 说明 |
| --- | --- | --- |
| `traffic.enabled` | `true` | 交通总开关；关掉后已有车辆会在后续几步内清空 |
| `traffic.densityPercent` | `100` | 车辆密度百分比，100 ≈ 每 45 格一辆；0 不生成，上限 400（每维度最多 96 辆） |
| `traffic.signalGreenSeconds` | `10` | 红绿灯绿灯时长（秒），2 ~ 60 |
| `traffic.signalYellowSeconds` | `2` | 红绿灯黄灯时长（秒），1 ~ 10 |

- `TrafficManager` 每 tick 把这两个值同步给模拟线程，所以改配置不需要重启、也不需要重建世界。
- 密度调低时多出来的车会逐步移除，不会一瞬间全部消失。
- `/cines traffic` 会显示 `enabled`、`density` 与当前车辆数。

### 3.10 道路限速

- 每条道路多了一个**限速**属性（`LineSegment.speedLimit`，单位格 / 秒）：
  - `0` = 不限速，车辆按自己的巡航速度开；
  - 正数 = 这条路的目标速度，交通模拟会按这个速度行驶（最高 64 格/秒）。
- 在道路属性面板（左键点道路）里改，保存后服务端校验并广播，客户端和交通模拟都立刻用新值。
- 老存档没有这个字段时按“不限速”读入；限速也进 NBT 和网络编解码。
- 转弯 / 红灯 / 跟车仍然会在限速基础上继续减速，限速只是上限目标。

### 3.11 每方向车道数与车道宽度

- 每条道路可以单独设置**每个方向几条车道**（1 ~ 8）和**车道宽度**（0.5 ~ 16 格），在道路属性面板里编辑。
- 总宽度 = 每方向车道数 × 车道宽度 × 方向数（双向乘 2）；改车道数或车道宽度时总宽自动重算，只改总宽时车道数不变。
- 交通模拟按这些参数拆车道：双向路左右半幅各 1 ~ 8 条、单向路整条居中排开；跟车只在同一车道内排队。
- **超车**：同车道前车太近、自己又被压慢时，会尝试换到相邻车道；换道前检查目标车道前后 8 / 4 格内没有车，换完冷却 2 秒，离路口 3 格内不换。道路的“可变道”属性关掉后完全不会换道。
- 渲染：不再画整条路带，只画两侧白色细边线 + 每车道中心的细虚线 + 边线上指向车道中心的三角（间隔约 1 格），车道越多线条越密；不再有路口补缝三角形。
- 渲染信号灯时会根据 `RoadJunctions` 推出来的路口来向反推每个来向的灯杆 / 灯头，所以多车道、不同宽度的道路交汇处也能正确画出多个来向。
- NBT 与网络编解码都增加了车道数字段；老存档缺这个字段按每方向 1 条读入。

## 4. 架构概览

```
com.gy.cines
├── Cines                   Mod 入口，注册物品与创造页签
├── data                    LineSegment（道路）、Poi（兴趣点）、RoadJunctions（路口推导）
├── item                    RoadManager / CurveEditor / RoadEraser / PoiTool
├── client
│   ├── RoadPlacement       单条拖拽
│   ├── BatchRoadPlacement  批量 / 车道拖拽
│   ├── CurveEditorPlacement曲线编辑器交互
│   ├── PoiPlacement        POI 放置与拾取
│   ├── ClientEditDefaults  客户端默认编辑属性缓存
│   ├── ClientKeyMappings   G / B / N 按键
│   ├── Navigation          客户端导航状态
│   ├── NavigationHud       导航 HUD
│   ├── gui/                LDLib2 界面（设置、道路属性、POI、导航列表）
│   └── render/             世界渲染与客户端数据缓存
├── path                    PathGraph / PathEdge / PathResult / DijkstraPathfinder
├── traffic                 TrafficSimulation（线程/快照交换）、TrafficEngine（生成 / 跟车 / 让行 / 选路）、TrafficNetwork（有向路网）
├── network                 payload 与客户端 / 服务端 handler
├── server                  ServerRoadInteractions（权限与请求校验）
│   └── data                CinesDataManager（SavedData）、DataValidator、RoadEditSettings
├── command                 /cines addline、/cines removeline、/cines traffic 调试命令
└── util                    RoadNetwork、RoadPicker、RoadUtil 几何工具
```

### 4.1 数据与持久化

- 每个维度一份 `CinesDataManager`（`SavedData`，名字 `cines_data`），内部用 `LinkedHashMap<UUID, ...>` 保存线段和 POI。
- 每次修改 `revision++`，交通模拟用它判断是否需要重建快照。
- 线段 NBT 字段：起点 / 终点 / 控制点、宽度、颜色、方向（按名字存储）、可变道、UUID、限速、每方向车道数、停止线距离 `stopDistance`；缺少新字段的旧存档按默认值读入（控制点=中点、双向、可变道、不限速）。
- POI NBT：位置、类型（按名字存储，未知类型退成 OTHER）、名称、颜色、UUID、是否可导航、居住人数（老存档缺这个字段时住宅补默认 4、其它类型 0）。
- 路口 NBT：`junctions` 列表，每项是路口位置（厘米量化坐标）+ UUID + 走向标开关 / 人行道开关 / 人行道宽度 + 可选的走向表 `laneLinks` + 可选的红绿灯参数（停止线距离存在每条路里）（绿灯 / 黄灯 / 相位偏移 / 横向偏移 / 纵向偏移 / 杆高 / 相位互换）；只有附属物、没有灯的路口也会存下来。没有这个列表的老存档：先把旧的 `signals` 升级成路口记录，再没有就按默认值读入。

### 4.1.1 路口推导（data/RoadJunctions + data/Junction）

- `RoadJunctions` 的输入是 `List<LineSegment>`，输出 `List<Junction>`（路口坐标 + 来向），纯数据逻辑、不碰客户端，方便离线测试。
- 候选节点 = 所有道路端点 + `crossings()` 求出的两两交叉点（对每条线按 0.5 格步长采样成折线，只对包围盒可能相交的线段做 XZ 求交，按 0.5 格网格去重）。
- 每个候选节点收集来向：端点臂（起点 / 终点，`outward` 指向节点外侧）+ 所有“从该点穿过”的线的 ±切线；再按 90° 分箱去重，宽度取该来向里最宽的道路。
- 臂数 ≥ 3 才算路口，所以普通拐弯、直路端点都不会误判，而“横路从节点中间穿过”的丁字路口和两条长路交叉的十字路口都能识别。
- `Junction` 是路口自己的数据（`position` / `id` / `junctionArrows` / `crosswalk` / `crosswalkWidth` / 可选 `signal` / `laneLinks`），红绿灯只是它的一个可选字段；老存档里独立的 `signals` 会在读档时并入。

### 4.2 网络与安全

- 客户端只“提议”编辑，所有写操作都发请求给服务端；服务端校验权限、频率、坐标范围、宽度、长度、名称和数量上限（每维度 4096 条线段 / 4096 个 POI）后才落库并广播。
- Payload：
  - 服务端 → 客户端：`FullSyncPayload`、`DataUpdatePayload`、`EditDefaultsSyncPayload`、`TrafficStatePayload`（每 3 tick 一帧车辆位置 + 模拟时钟）、`JunctionSyncPayload`（进服 / 修改后整份下发路口数据与红绿灯）
  - 客户端 → 服务端：`DataRequestPayload`、`DataRequestPath`、`EditDefaultsPayload`、`JunctionRequestPayload`
- 因 `StreamCodec.composite` 最多 6 个字段，10 字段的 `LINE_CODEC` 和 7 字段的 `POI_CODEC` 都为手写编解码，读写顺序必须与 record 参数顺序一致。

### 4.3 寻路
- 节点 = 坐标量化（×100 取整）后相同的道路端点，与 `RoadNetwork` 判定一致。
- 导航不只看端点：`PathGraph.fromLinesWithAnchors(lines, anchors)` 会把起点 / 终点吸附到最近的道路曲线上（`ANCHOR_STEP = 0.25` 格采样），人在路中间时路线从脚下开始，POI 在路边时最后一段也贴着路。
- 边权为曲线采样长度（32 段），弯道不会被低估。
- 单向只连正向；变道边用空间分桶避免 O(n²)，同向判定用起点→终点方向的点积 ≥ cos20°。
- `PathEdge.laneChange` 标记变道边，`PathResult.points` 对变道边直接接目标节点、不采样曲线。
- 图每次按需从线段重建（毫秒级），避免维护容易失步的节点表。
- 端点落在另一条路中间时（放置吸附导致的丁字接法，那个点不是旧路的端点）会“焊”到那条路上：`PathGraph.weldEndpointsToCurves` 给该端点补上驶入 / 驶出那条路两个方向的边，导航不再判定“无法到达”。
- 导航起终点吸附到“端点 / 端点外侧”时，`PathGraph.addAnchor` 会复用端点坐标并补一条 0 代价的双向边；以前这里只加了重复节点、没有任何边，锚点孤立，`Navigation.build` 直接返回 UNREACHABLE——这是“导航总是无法到达该 POI”的主因。
- 两条角度不同的路在端点相接但不足 3 个来向时不算路口；`RoadJunctions.bends` 把这些节点标成拐角，渲染器只连接两条路“外侧”边线端点画一条细斜接线补住 V 形缺口（早先用停止线断面凸包，小夹角时会拉出一大块多边形，正是“诡异的连接方式”）。

### 4.4 交通模拟

- `TrafficSimulation` 在服务端启动一条守护线程 `cines-traffic`，固定 50ms 一步；单步时间被夹在 0.005 ~ 0.1 秒，线程被挂起时也不会一步跳出几格。
- 服务端主线程按 `revision` 变化构建不可变 `TrafficWorld` 快照发布；模拟线程用 `TrafficEngine` 算 `TrafficFrame`；双方只通过 volatile 引用交换不可变对象，无需加锁。
- `TrafficNetwork` 是模拟线程内的只读有向路网：节点为量化后的端点，边为 “线段 + 方向”，双向道路两条边、单向道路一条；每步的选路、路口判定和信号灯都用它。
- 路口信号灯（`TrafficSignals`）只对玩家手动放置的节点生效，服务端放行和客户端画灯共用同一套相位公式与同一个模拟时钟；没放灯的路口不控制车辆。
- 车辆内部用 “第几条边 + 进度 t” 表示，换边时把多出来的距离折算到新边上，沿真实贝塞尔曲线走，弯道不会切角。
- 从住宅出发的行程车由 `TrafficNetwork.route`（Dijkstra，边权是曲线长度）一次算好整条路线，之后逐条车道走，到目的地节点移除。
- 服务端每 3 tick 把各维度的车辆快照用 `TrafficStatePayload` 发给该维度的玩家；包里带模拟时钟，客户端靠它算信号灯颜色。没车且之前也没车、这个维度也没有道路时不发。

## 5. 操作速查

| 操作 | 效果 |
| --- | --- |
| 手持道路管理器 + 按住右键拖动 | 放一条道路 |
| 手持道路管理器 + 右键 + 左键拖动 | 批量放平行车道 |
| 手持道路管理器 + `B` | 切换弯道向左 / 向右 |
| 手持道路管理器 + `G` | 打开编辑器设置（新建道路默认值 / 显示道路 / 显示交通） |
| 左键点道路 | 打开道路属性面板 |
| 手持曲线编辑器 + 右键对准道路拖动 | 调整曲率 |
| 手持道路删除器 + 点击道路 | 删除道路 |
| 手持 POI 工具 + 右键节点 | 新建 / 编辑 POI |
| 手持路口配置器 + 右键路口 | 打开路口属性：人行道 / 走向标 / 走向配置，以及添加 / 移除红绿灯 |
| `N` | 打开 POI 导航列表 |
| `/cines addline`、`/cines removeline <id>` | 调试用增删线段（需要权限 2） |
| `/cines traffic` | 查看交通模拟状态与车辆数 |

## 6. 构建与验证

```bash
# 编译（离线）
JAVA_HOME=/tmp/jdk sh ./gradlew compileJava --offline --no-build-cache

# 启动客户端 / 服务端（需要完整依赖）
JAVA_HOME=/tmp/jdk sh ./gradlew runClient
JAVA_HOME=/tmp/jdk sh ./gradlew runServer
```

临时寻路回归测试放在 `build/pathtest/`（被 `.gitignore` 忽略，不会提交）：

- `PathTest`：38 项基础寻路 / 几何检查；
- `RoadAttrTest`：12 项单向、变道、宽度自适应变道检查；
- `LaneChangeWidthTest`：7 项：7 格宽车道在 7 格 / 2 格间距下能变道、30 格间距不能；2 格宽车道在 3 格间距能、4 格不能；单向道路只有正向边；
- `ArrowStyleTest`：10 项：深色路面白箭头、浅色路面黑箭头，以及路面颜色带透明度时箭头仍为不透明色；
- `TrafficNetworkTest`：19 项：双向道路拆成两条方向相反、各偏半幅的单向车道，单向道路居中；最短路按道路顺序给出车道、单向不能倒着走；每方向 3 条车道时一共 6 条、偏移 ±1/±3/±5，单向 2 条车道居中排开。
- `TrafficEngineTest`：16 组用例（含逐车循环断言，实测 1414 项）：没有 POI 就没有车、居民从住宅开车且贴着路面、单向不逆行、双向靠右、红灯停车、停止线距离可配置、直角弯减速、能开到目的地、到办公楼后开回家、停进 POI 的车不渲染而计入人数、早晚高峰 / 夜间车流差异、密度 / 开关控制、道路限速（3 / 20 格每秒）、每侧 8 条车道生成 17 条、多车道会换道超车（关闭可变道则不会）、排队时同车道中心距 ≥ 3 格（不穿模）、空世界、删路后车消失；
- `TrafficSignalsTest`：19 项：只有 3 条以上道路交汇才有灯（T 字 3 个、十字 4 个）、普通路段没有灯、对向同时同色、垂直方向不同时绿、一轮里红黄绿都会出现且结果确定；每个路口自己的配置（3 秒绿 / 1 秒黄）、相位偏移 1 秒、两组相位互换、停止线距离（存在路上）、越界参数被拒绝。
- `SignalPersistenceTest`：20 项：路口 key 稳定（厘米量化）、路口数据 + 红绿灯存盘 / 读盘字段不丢、再存再读仍然一致，以及老 `signals` 列表升级成路口记录。
- `JunctionLinksTest`：19 项：没有走向表时所有车道组合都允许、配置后只放行表里的组合、非法 / 重复 / 超量项被清洗、`laneLinks` 写进 NBT 再读回来不丢、`JunctionSyncPayload` 编解码往返不丢走向表。
- `RoadJunctionsTest`：11 项：单条直路没有路口、丁字路口（横路从节点穿过）1 个路口 3 个来向、两条长线交叉 1 个路口 4 个来向、普通拐弯不算路口、分段直路 + 支路只算 1 个路口 3 个来向。
- `TJoinRouteTest`（`path`）：3 项：端点对端点相连能走通、端点吸到另一条路中间（丁字接法）能走通、真正断开的两条路仍然不可达。
- `AngleJoinTest`（`data`）：7 项：直角相接不算路口但算拐角、直线延伸不需要补缝、丁字路口仍是 1 个路口 3 条来向。
- `NavAnchorTest`（`path`）：4 项：起终点正好落在两个端点、POI 在路边端点外侧、POI 在路尽头再往外、真正断开的两条路仍不可达。
- `StopMarkTest`（`client/render`）：32 项：四面十字、四条路都从中心朝外、共线道路（端点切向与来向对齐）、pass-through 两侧来向、`stopDistance=4` 时跟随、退化时不再落回路口中心——覆盖“节点重合时停止线选错路 / 退错方向”的回归。- `LaneRolesTest`（`client/render`）：6 项：双向路两个方向都有口、单行道终点在路口 = 只进口、起点在路口 = 只出口、路口在路中间 = 进出口都有、端点对不上时兜底、批量平行车道判定一致。
- `LaneGuidanceTest`（`client`）：8 项：车道中心偏移、直角路口最大夹角 < 65°、配置 laneLinks 不丢路线、空维度退回中线。
- `HeadingSmoothingTest`（`traffic`）：4 项：单步转角不超过 360°/s、有中间朝向帧、累计转过 ≥ 60°（车不再瞬间转向，过弯是弧线）。


运行方式：

```bash
CP="build/classes/java/main:build/moddev/artifacts/neoforge-21.1.267-merged.jar:$(find <gradle-cache>/modules-2 -name '*.jar' | tr '\n' ':')"
/tmp/jdk/bin/javac -cp "$CP" -d build/pathtest/out build/pathtest/*.java
/tmp/jdk/bin/java -cp "$CP:build/pathtest/out" com.gy.cines.traffic.TrafficEngineTest
/tmp/jdk/bin/java -cp "$CP:build/pathtest/out" RoadJunctionsTest
```

当前状态：`compileJava` / `build` 通过（产物 `build/libs/cines-1.0.0.jar`）；`LaneChangeWidthTest` 7 项、`ArrowStyleTest` 10 项、`TrafficNetworkTest` 19 项、`TrafficEngineTest` 1556 项、`LaneGuidanceTest` 8 项、`HeadingSmoothingTest` 4 项、`TrafficSignalsTest` 19 项、`SignalPersistenceTest` 20 项、`RoadJunctionsTest` 11 项、`TJoinRouteTest` 3 项、`AngleJoinTest` 7 项、`NavAnchorTest` 4 项、`JunctionLinksTest` 19 项、`StopMarkTest` 32 项、`LaneRolesTest` 6 项全部通过；中英文 lang JSON 校验通过。

### 本机实测（2026-12-06）

用 dev 客户端直接进入 `Dev` 存档做了一次可视化验证（`--quickPlaySingleplayer Dev`，验完已把该临时参数从 `build.gradle` 撤掉）：

- 道路、路口补缝、双向箭头都渲染正常：双向道路两条半幅各有一组箭头、方向相反；
- `cines-traffic` 线程正常启动，路上能看到车辆沿各自方向行驶，间隔几秒两次截图的车辆位置确实变了；
- 会话日志里没有渲染 / 网络异常。
- 视野里那个交叉只是两条路在几何上交叉、端点并不重合，不构成“3 条以上道路交汇”的路口节点，所以没有信号灯。
- 另复制了一份 `CinesTest` 世界、在出生点附近加了一个丁字路口再进游戏：路口确实生成了信号灯（红 / 黄都看到了），车辆在路口排队；顺带确认道路属性面板能正确读出线段的起终点 / 宽度 / 颜色 / 方向。测完已删除 `CinesTest`，`Dev` 存档未被改动。
- 第一版信号灯是竖直薄片，俯视时会缩成一条线，已改成小方块。
- 另用带住宅（默认 4 人）+ 办公 POI 的副本世界确认：路上正好 4 辆车（受居民数限制），轿车 / 货车的大小与座舱、轮子都正常显示，车辆在住宅—办公之间往返。
- 再进同一个副本世界确认新渲染：双向路中间的黑色虚线、左右两组方向箭头、车头灯 / 车窗 / 轮子，以及住宅 POI 的红色房子图标都正常。
- 用带丁字路口 + 住宅 / 办公 / 兴趣 POI 的副本世界确认：路口立起了带灯杆、灯头、红黄绿灯面的真实信号灯（能看到一边红、一边绿），POI 上方有名称 + 人数的文字标签，停进 POI 的车确实从路上消失。
- 修复过一次 `IllegalStateException: Not building!` 崩溃：POI 文字标签原来用共享的 `BufferSource.endBatch()` 整体冲刷，会把还在用的 DEBUG_QUADS builder 结束掉；现在文字改用独立的 immediate buffer，只冲刷自己的那一份，实测进游戏 35 秒无异常。

### 本机实测（2026-12-12，车道与路口重绘）

- 进游戏确认：路面不再填充（草地直接透出）、两侧边线与每车道中心的细虚线都在、边线上有指向车道中心的三角；车辆、信号灯照常显示。
- 第一次实机没看到路口白框：查下来是路口判据问题——丁字场景里横路是“穿过节点的一条长线”，没有端点落在节点上，来向只数到 2 个。把推导抽到 `RoadJunctions` 并加入“穿过的线”和“两条线交叉点”后，离线测试 9 项全过（丁字 3 臂、十字 4 臂、拐弯 0）。
- 当时没能拿到新的实机截图：游戏窗口不在前台时 MC 不出新帧（PrintWindow 只能拿到旧帧或空白），后来在前台跑客户端时补上了白框 / 走向标的截图。
- 期间还修了一次启动崩溃：`generateModMetadata` 没有指定 `filteringCharset`，模板里的中文按平台默认编码展开，生成的 `neoforge.mods.toml` 不是合法 UTF-8，客户端报 “file is not a valid mod file”；在 `build.gradle` 里加 `filteringCharset = 'UTF-8'` 后恢复。

### 本机实测（2026-12-12，路口数据与白色细标线）

- 进游戏确认：标线全部改成白色细线（边线 / 中线 / 车道虚线都比之前细一档），路面仍然完全不填充；不同宽度的道路在路口处按各自臂宽衔接，没有出现“宽路把窄路盖住”的错位。
- T 型路口出现白色矩形边框，新建支路后边框和路口走向标立刻跟着更新；停止线贴在弯道上（沿曲线退到配置距离），不再横切弯道。
- 用路口配置器右键路口弹出“路口属性”面板：人行道宽度 / 画人行道 / 画路口走向标 / 添加红绿灯 都在界面里正常显示并可改（停止线距离已经移到道路属性面板）。
- 手持路口配置器时节点圆盘仍然显示；这次同样没能截到“前台运行”的稳定画面（游戏窗口不在前台时客户端会暂停），截图是在窗口刚激活时抓的。
- 实机截图：工作区里的 `mc-new.png`（配置界面）、`mc-new2.png`、`mc-new3.png`（白色标线 / 路口边框 / 走向标）。

### 本机实测（2026-12-12，路口管理器 / 白色细标线 / TMPE 走向标）

- 标线：路面依然完全不填充，边线与车道点线都是白色细线；点线缩到 0.35 / 0.45，远看更像虚线点阵。
- 路口：白框改成“各来向停止线 + 车道总宽”的凸包；同一来向上的并行车道（批量建路）宽度**相加**（`RoadJunctions.addArm`），所以白框边等于“车道宽 × 车道数”，不同宽度的路衔接处不再错位；在丁字路口上新建支路后，边框与走向标同帧更新（`junctionShapes` 每帧按道路签名重建）。
- 走向标：每条进口车道一条弧线，只连它能到的出口车道，不画掉头；弧线用贝塞尔 + 逐段四边形描边，箭头落在出口停止线前 0.1 格。
- 车道口分进口 / 出口：`ArmMark` 增加 `inlet` / `outlet`（双向路都有；单行道端点判断，路口在路中间时两个方向都有），`lanePoint(lane, entering)` 分别落在进口半幅和出口半幅；停止线只画进口车道，走向弧线从进口点连到出口点。
- 世界内划线改为「先点进口、再点出口」：没选中时只高亮进口口，选中后只高亮出口口，点错会提示“先点驶入路口的车道口 / 再点驶出路口的车道口”；同一方向的每条车道都有独立的选中点和走向，不再是“一个方向一条”。
- 左键不再破坏方块：`JunctionTool.canAttackBlock` 返回 false，客户端 `PlayerInteractEvent.LeftClickBlock` 在手持配置器时取消，左键只用于选车道口。
- 停止线错位修复：`stopMark` 以前在**所有**道路里挑“离节点最近”的线，路口处多条路端点重合时可能选中别的路——端点切向恰好与来向对齐就会被判成同向、`walkBack` 立刻越界返回节点本身，于是停止线塌在路口中心且朝向错误；现在先用该来向自己的 `sources`（同一条路的并行车道），退的方向按“从线的哪一端走”判断（起点端 +、终点端 −），采样后再三分搜索细化到最近点，仍找不到才退到节点外侧 `stopDistance` 处，绝不落回中心。
- 停止线：距离改由每条路自己的 `stopDistance` 决定，道路属性面板可直接改（0.5~12 格）；斑马线移到停止线外侧，不再压在路口里。
- 界面：四个面板都套了 `EditorGui.fitToScreen`，把窗口缩小后按钮不会再被裁掉。
- 截图：工作区 `v4.png`（丁字路口边框 + 走向标）、`v5.png`、`v6.png`（点线 / 停止线 / 人行道）。

## 7. 已知限制 / 待办

- 信号灯只有两组相位（直行对放），没有左转专用相位；黄灯对车流按“可通行”处理，不会强制停车。
- 路口走向标按“车道 → 车道”矩阵画，可以在“走向配置”里逐格开关，但交通模拟本身还没有读这张表（车流仍按最短路走，不强制按车道功能转弯），也没有导向线内轮差。
- 路口边框是凸包：来向不是 90° 正交叉（比如三条路斜交）时，边框会切出斜角，暂时没有更细的多边形。
- 客户端每 3 tick 收到一次车辆位置，靠两点插值（150ms）追上去：正常情况看不出来，卡顿时会短暂落后于服务端位置。
- 车辆和 POI 图标都还是几何拼出来的低模（没有贴图 / 实体模型 / 发光贴图）；车辆只有轿车 / 面包车 / 货车三种几何车型，没有公交、挂车等更多车型。
- 居民的工作地点 / 兴趣 POI 是“推导”出来的（按住宅 ID + 序号），没有单独存进存档；POI 增删后分配可能变化。行程按“上班 →（兴趣）→ 回家”走，有早晚高峰的车流缩放但没有精确的作息表（深夜仍会有少量出门），也没有真正占用 / 释放建筑容量。
- 红绿灯的相位（绿灯 / 黄灯 / 偏移 / 互换）和位置（横向 / 纵向偏移、杆高）已经可以按路口单独配置；但没有“左转专用相位”这类更复杂的相位组。
- 超车只发生在“同一条路内部”的相邻车道：不会跨到另一条平行道路（批量放出的独立线）去；也没有避让行人的逻辑。
- 变道只在道路分段端点生效（现在一条拖拽只有一段，所以长路上基本只能在端点换道；超过 256 格才会额外分段）。
- 单向道路不禁止玩家逆向行驶，只在寻路 / 导航与交通模拟时生效。
- 道路渲染使用 `RenderType.DEBUG_QUADS`，Veil 依赖已引入但尚未用于自定义着色器。
- POI 只依附道路节点；节点被删除后 POI 会被清理。
- 路口靠几何推导：采样折线求交会把“立体交叉（上跨 / 下穿）”也算成路口，暂时没有高度判定；路口数据按位置（厘米量化）存，路口被删掉后对应数据会变成孤儿记录，暂不自动清理。
- 无游戏内自动化测试；道路标线、路口边框、停止线、路口走向标、路口属性界面与直线 / 弯道模式已在本机实测过；POI 点击、编辑器设置界面（G）、导航高亮与变道路线还没有逐一实测。
- “走向配置”矩阵界面和世界里划线交互都只做了离线测试（`JunctionLinksTest`：数据 / 存档 / 网络包）；受本轮限制（用户要求不要开游戏）没有实机复核，界面排版和点击手感可能还要再调。
- 无节点交叉路口（两条长线十字交叉）的“配置器拾取 + 服务端放行 + 红灯停车”只有离线测试（`RoadJunctionsTest` 11 项 + 引擎回归）；没有实机验证过拾取手感和停车位置。

## 8. 近期提交

```
d93b00f 车道→车道走向矩阵 + 逐车道停止线：走向配置界面、Junction.laneLinks 存档与同步、停止线按车道分段、弯道车道长度吸附停止线
28644d8 停止线错位修复：端点重合时按来向自身道路退距离、退化时退到路口外侧、StopMarkTest 回归
94f8310 路口管理器与道路标线返工：走向标按车道弧线、白框凸包贴合各来向、人行道外移、停止线按路调整、直线/弯道模式
2b53ceb 路口走向划线编辑：世界内点选车道口连线、同批车道一起调停止线
812d535 把红绿灯并入路口数据，重做路口与标线渲染
01f86c9 Redraw roads as lane markings only and give junctions borders, crosswalks and junction arrows
7fd2284 Place traffic lights manually and add a remove button to the signal UI
51ae243 Keep queued cars from overlapping and give the signal tool a proper icon
02dc3bd Let every traffic light be configured individually (phases and position)
cb09c11 Fix the Not building crash by giving POI labels their own immediate buffer
d6e126f Add a README for testers with install steps, controls and configs
f5ad899 Document overtaking
6765a93 Let vehicles overtake by changing to a clear adjacent lane
6f2910d Give every road configurable lanes per direction and lane width
4131337 Allow up to eight lanes per side and give roads an editable speed limit
c8923ac Render real traffic lights, gate traffic on residents, hide parked cars and label POIs
923a6a4 Draw dashed centre lines on two-way roads and persist the client display toggles
26763b0 Scale traffic with the in-game time of day and prefer work trips in the morning
b209990 Interpolate vehicle motion between updates, add road/traffic display toggles and type icons for POIs
b69c2dc Make residents stay about ten seconds at their workplace before driving home
ad6bfdc Add POI residents with fixed workplaces and interest POIs, and make trips return home
103f120 Spawn traffic from residential POIs, model cars properly and draw stop lines
2905742 Slow vehicles for turns and add headlights, brake lights and heading smoothing
aaec8d5 Draw traffic signal lamps as small cubes so they stay visible from above
f51c2f3 Split two-way roads into two one-way lanes and draw arrows for each direction
27f57f7 Make traffic density and the traffic toggle configurable, and brake for yellow lights
b7cbd7e Add automatic traffic lights at intersections and make vehicles stop at red
793f878 Fix reverse-direction headings, keep two-way traffic on its own side, smooth vehicle motion
54c212c Simulate traffic vehicles server-side and render them on the client
e5b0045 Make batch lane spacing follow road width so wide lanes can change lanes
2e36434 Make lane-change range follow road width and draw one-way arrows.
9ae7a52 Give roads a direction and lane-change flag, and prune orphaned POIs
5cc402f Show the live remaining road distance in a navigation HUD.
ebf9108 Start navigation from the live player position and stop it at the POI.
b555a6b Route navigation along road curves and let players choose bend direction
0db2fd2 Add node-anchored POIs with navigation and pathfinding
131754c Center new roads on blocks and add a road eraser item
e04c3fb Stop editor gestures from breaking blocks and add curve editing
5e9f7f8 Make lane count adjustable, curve the drag, and close the ribbon seams
10f25aa Add batch lane placement with a grid-aligned polyline
8896e18 Add curved roads, automatic segment splitting and drag placement
```
