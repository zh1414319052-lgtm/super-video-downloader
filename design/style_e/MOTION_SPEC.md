# 超级视频下载器 · 液态霜紫流光（风格 E）动效与交互规范

本规范定义 Android 原生 Views / XML 端的微交互与转场参数，严格遵循流畅度优先与无障碍减弱动效原则。

## 1. 全局时间曲线与无障碍策略
- **标准微交互（Press / State）**：`120ms` 压下、`180ms` 弹回，`FastOutSlowInInterpolator`（对应 `cubic-bezier(0.4, 0, 0.2, 1)`）。
- **浮岛/横幅进入与退出**：`220ms` 进入（`DecelerateInterpolator(1.8f)`）、`160ms` 退出（`AccelerateInterpolator(1.5f)`）。
- **底栏流光胶囊滑动**：`240ms` 位置平移动画（`FastOutSlowInInterpolator`），仅变更 `translationX` + 颜色过渡，不触发布局重算。
- **减弱动效降级**：所有自定义 `ViewPropertyAnimator` / `ValueAnimator` 均读取 `Settings.Global.ANIMATOR_DURATION_SCALE`；当值为 `0f` 时自动跳过位移与缩放动画、直接落到终态。
- **可打断原则**：所有动画启动前先调用 `view.animate().cancel()`，连续点击底栏、按钮或多次打开/关闭菜单绝不排队卡顿。
- **性能守则**：列表项（`RecyclerView` / `GridView`）禁止使用 `RenderEffect` 实时逐项模糊；所有毛玻璃层次通过轻量化渐变背景、1dp 顶缘高光描边与软色散阴影实现，确保真机 60fps/120fps 零掉帧。

## 2. 关键交互清单
| 场景 | 触发条件 | 运动属性 | 时长 / 曲线 | 打断处理 |
| --- | --- | --- | --- | --- |
| 底部悬浮胶囊切换 | 点击浏览器 / 进度 / 视频标签 | 激活胶囊 `translationX` 滑动 + 图标微缩放 `0.92→1.0` | `240ms` FastOutSlowIn | `animate().cancel()` 立即转向新目标 |
| 主按钮 / 霜白胶囊按压 | `ACTION_DOWN` / `UP` / `CANCEL` | `scaleX/Y: 1.0 → 0.97 → 1.0` + `alpha: 1.0 → 0.92 → 1.0` | `110ms` / `160ms` | 取消中段动画并立即回弹 |
| 剪贴板链接检测卡片 | 首页恢复且检测到新链接 | `alpha: 0→1`, `translationY: -10dp→0` | `220ms` Decelerate | 重复刷新不重播已显示卡片 |
| 剪贴板卡片关闭 | 点击 `×` 或 `解析下载` | `alpha: 1→0`, `translationY: 0→-8dp` 后 `GONE` | `160ms` Accelerate | 关闭中再次点击安全忽略 |
| 首页浮岛入场 | 首页首次创建视图 | 仅温和淡入 `alpha: 0.92→1.0`（无夸张弹跳） | `180ms` Decelerate | 立即完成，不阻断首帧点击 |
| 弹窗与溢出菜单 | 打开 `⋮` 菜单 / 对话框 | 霜白高不透明卡片（96%+ 不透字），系统平滑缩放淡入 | `180ms` | 支持点击外部立即关闭 |
| 视频播放器 HUD | 单击画面显隐控制层 | 顶/底控制栏 `alpha` 淡入淡出 | `180ms` | 双击/拖动优先取消显隐延迟 |
