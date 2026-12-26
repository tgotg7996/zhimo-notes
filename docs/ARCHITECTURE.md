# 架构

单 Activity，界面全部用代码搭建。画布是一个自定义 View（`BoardView`），画面由分块缓存（`Tiles`）提供。源码都在 `app/src/main/java/cn/zhimo/study/`。

## 分层

```mermaid
flowchart TD
  subgraph UI[界面]
    MA[MainActivity] --- TB[Toolbar]
    MA --- LV[LibraryView]
    MA --- NM[NodeMenus / ColorPicker / 各面板]
    MA --- IM[Imports / Pictures]
  end
  subgraph IN[交互]
    BV[BoardView] --- OW[Ownership]
    BV --- HI[History]
    BV --- NB[Nib]
  end
  subgraph CORE[内容]
    MD[Models: Doc / Node / Item]
    MP[Maps 排版]
    SI[SpatialIndex / Slot]
  end
  subgraph RENDER[画面]
    TI[Tiles 缓存] --> SC[Scene]
    SC --> PL[Plate]
    SC --> IK[Ink]
    WE[Wet 湿墨] --> EA[Easel]
  end
  subgraph DATA[存储]
    ST[Store]
    SH[Shelf]
  end
  UI --> IN
  IN --> CORE
  IN --> RENDER
  RENDER --> CORE
  UI --> DATA
  DATA --> CORE
```

## 坐标系

| 名称 | 含义 |
| --- | --- |
| 世界坐标 | 节点和无归属对象的坐标 |
| 节点内坐标 | 有归属的 `Item` 存相对所属节点的坐标，节点位置是 `(x, y)` = 左边缘、垂直中心 |
| 缩放 `zoom` | 每个世界单位多少 dp，上限 64 倍 |
| `scale` | `zoom × 屏幕密度`，每个世界单位多少像素 |
| 层像素 | `世界坐标 × scale`，原点是世界原点 |
| 屏幕坐标 | `原点 + 层像素`；原点由视图中心和 `Doc.cx/cy` 算出 |

除缩放手势途中外，原点取整，缓存小块和屏幕像素一一对应。小块、湿墨和局部补画都用层像素，所以同一处内容不管谁、什么时候画，落到的像素相同。

## 数据流：一笔从触摸到落盘

1. `BoardView.onTouchEvent` 收到手写笔按下，`Nib.begin`，之后每个事件（含历史点）`Nib.add`。`Nib` 按真实时间滤波，合成压感和速度，做起笔造型。
2. 每帧 `onDraw`：`Tiles.frame` 贴出缓存（书写时要求精确画面），`Ink.buildLive` 只重建笔画尾部，`Wet.paint` 用 CPU 把变化的那一小段画进 256 像素的湿墨方块。
3. 抬笔：`Nib.end`、补收锋，生成 `Item`（`pts` 为 x、y、压力三元组）。
4. 决定归属节点（`Ownership`），有归属时把坐标换算成节点内坐标。
5. 加入 `Doc.items` 和 `SpatialIndex`。如果缓存此刻精确完整（`Tiles.steady`），湿墨直接叠进缓存小块，不重画；否则标记该区域补画。
6. 记一条撤销记录（`History`）；需要时安排自动避让（停笔约 1.5 秒后重排）。
7. `MainActivity.changed()` 延迟 1.2 秒调用保存：主线程 `Store.snapshot` 取副本，单线程 `io` 写 `.tmp`、`fsync`、校验，旧文件改名为 `.bak`，`.tmp` 改名为 `.zm`。`onStop` 时立即保存并最多等 4 秒。

## 数据流：一次缩放

1. 第二根手指落下，`BoardView` 进入 `PINCH`，移动时更新 `zoom`、`cx`、`cy`。
2. `Tiles.frame` 发现缩放与正在显示的一套（shown）不符：先把旧小块拉伸着贴出来，铺不满的地方由低清底图（under）垫着。
3. 拉伸超过 1.5 倍、停住超过 100 毫秒，或缩小时四周快露白，就按新缩放建一套（next），主线程取 `Scene.Shot`，后台线程逐块画。
4. next 里需要的小块全部画好后，隔一帧再整套换上，不会一块块冒出来。
5. 手指离开后只要最终清晰度；空下来时再备好四周一圈小块和底图。

如果手指停下时现有画面铺不满屏幕，`Tiles` 会同步画完这一帧。

## 画面缓存

- `Tiles` 按层像素切 512 像素小块，每块四周多带 8 像素，拉伸时接缝取得到邻块的像素。
- 三套：**shown** 正在显示；**next** 缩放或排版变化后备好整套再换；**under** 约四分之一清晰度、范围大得多的底图。
- 每块有内容版本号。内容变化时 `damage(rect)` 记下区域：看得见的小范围在下一帧用 `Easel` 当场补画，其余标记过期交给后台。
- `Easel` 在稍大的底板上画（四周多 40 像素再裁掉），避免曲线在边界被截断后抗锯齿不同。
- 正在拖动或缩放的对象不进缓存，由 `onDraw` 直接画在手势位置。
- 换下的位图隔两帧再复用；备用池有上限，多出的交给后台线程回收。内存紧张时 `trim()` 只留眼前的。

同步绘制（主线程和后台一起画、画完才返回）发生在：换文档后第一帧、排版变化同时镜头也跳走、书写/擦除/拖节点时画面不精确、静止时画面铺不满，以及生成笔记封面。排版变化而镜头没动（展开节点、自动避让）时先留着旧画面，后台备好新的再换。

## 线程

| 线程 | 做什么 |
| --- | --- |
| 主线程 | 输入、文档修改、排版、索引、贴图、湿墨和小范围补画 |
| 画图线程 `zhimo-tile`（1 到 4 个，按核数） | 画缓存小块、回收位图 |
| `io`（单线程） | 保存、导入导出、文件界面的磁盘操作、更新安装包校验 |
| `decoder`（2 线程） | 图片和封面解码 |

文档只在主线程改。后台画图只读 `Scene.Shot`：不可变的 `Plate`、查询出的 `Slot` 列表、已解码位图。`Item` 放上画布后不再改几何和内容；仅有的惰性缓存是轮廓 `path`（`volatile`）和文字排版（绘制时对对象加锁）。每个线程有自己的 `Scene`（自带画笔）。

## 文件格式

应用私有目录 `files/` 下：

- `docs/<id>.zm`：一个笔记，另有 `.bak`（上一份完好版本）
- `images/<uuid>.img`：导入的原图
- `thumbs/<id>.webp`：笔记封面
- `library.json`（带 `.bak`）：文件夹和回收站索引

`.zm` 是 `DataOutputStream` 写出的二进制（大端）：

```
int MAGIC(0x5A4D4431)  int VERSION(1)
string 名称
float cx, cy, zoom
int 根节点数；每个节点（递归）：
  string id, title；int episode；boolean collapsed
  float x, y, w, h, rx, ry；int color；int 子节点数；子节点…
int 对象数；每个对象：
  string id, 归属节点 id（空串为无归属）
  int kind（0 钢笔，1 铅笔，2 马克笔，3 图片，4 文字）；int color
  float width, sensitivity, x, y, w, h
  string 图片文件名或文字内容
  int 浮点数个数；float[]（x, y, 压力）
long CRC32
```

字符串是 `int` 长度加 UTF-8 字节。读取时校验 CRC、数量上限和数值有效性，主文件坏了读 `.bak`。`episode` 大于 0 是讲次，-1 表示这个节点是课件（`Node.SLIDES`），旧版本会把它当普通节点显示。备份文件是 ZIP：`doc.zm` 加 `images/`，导入时图片换新名字。格式细节以 `Store.java` 为准。

## 撤销模型

- `History` 维护撤销和重做两个栈，最多 300 条，换笔记时清空，不写盘。
- 对象修改记为「删了哪些、加了哪些、在什么位置」；一次橡皮拖动合并为一条。由于对象不可变，撤销就是把旧对象换回来。
- 结构修改（节点增删、折叠、移动、手动调距、合并）记为一对正反操作，可带一个参照节点，使它在屏幕上的位置不变。
- 自动避让本身不进撤销栈，它由排版重新算出。

## 类职责

| 类 | 职责 |
| --- | --- |
| `MainActivity` | 生命周期、打开/保存、按键分发、文件选择结果 |
| `Toolbar` | 工具栏搭建与状态 |
| `Pictures` | 图片缓存与解码 |
| `Imports` | 粘贴、拖入、分享、收件箱导入 |
| `NodeMenus` | 长按菜单与节点结构编辑 |
| `ColorPicker` | 取色 |
| `Dialogs` | 通用输入框、确认框、帮助 |
| `BoardView` | 画布：手势、工具、选区、内容增删改 |
| `Ownership` | 决定新笔迹归属哪个节点 |
| `History` | 撤销重做 |
| `Models.java`（`Node`、`Item`、`Doc`） | 数据模型 |
| `Maps` | 导图排版、自动避让、课件定位、命中判断 |
| `Slides` | 课件包的读取、备份和放入 |
| `Plate` | 排版后的不可变导图底稿 |
| `Scene` | 把内容画到任意位图 |
| `Tiles` | 分块画面缓存 |
| `Slot` | 画布对象在建索引时的快照 |
| `SpatialIndex` | 对象的均匀网格索引 |
| `Easel` | 带余量的底板，用于局部补画 |
| `Wet` | 正在写的一笔 |
| `Nib` | 采样点滤波和笔锋造型 |
| `Ink` | 笔迹轮廓、绘制、像素擦切分 |
| `HoverCue` | 笔影和悬停光标 |
| `ClipPaste` | 解析剪贴板和拖入内容 |
| `Store` | 笔记文件读写、备份导入导出、课程模板 |
| `Shelf` | 文件夹和回收站索引 |
| `LibraryView` | 全屏文件界面 |
| `Pop` | 圆角菜单和面板 |
| `Art` | 文件界面的自绘图形 |
| `BrushPanel` | 粗细和压感面板 |
| `SelectionBar` | 框选浮条和拖线绑定 |
| `PenKeys` | 手写笔实体键 |
| `PenPanel` | 笔按键面板、笔影开关和深浅 |
| `Updater` | 应用内更新 |
