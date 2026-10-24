/*
 * 频道表（鸿蒙版）。
 *
 * 与 android/assets/channels.json、windows/channels.json **同源**。
 * 这里直接内联成 ArkTS，不走 rawfile 读取 —— 一来省掉异步读取与类型断言，
 * 二来数据量本来就不大（62 个台），构建期定型反而更不容易出错。
 * 改台单时记得三端同步（Android / Windows / Harmony）。
 */

export class Ch {
  name: string;
  pid: string;
  vip: boolean;

  constructor(name: string, pid: string, vip: boolean) {
    this.name = name;
    this.pid = pid;
    this.vip = vip;
  }
}

export class Group {
  key: string;
  name: string;
  list: Ch[];

  constructor(key: string, name: string, list: Ch[]) {
    this.key = key;
    this.name = name;
    this.list = list;
  }
}

export const GROUPS: Group[] = [
  new Group('cctv', '央视', [
    new Ch('CCTV-1 综合', '600001859', false),
    new Ch('CCTV-2 财经', '600001800', false),
    new Ch('CCTV-3 综艺', '600001801', true),
    new Ch('CCTV-4 中文国际', '600001814', false),
    new Ch('CCTV-5 体育', '600001818', false),
    new Ch('CCTV-5+ 体育赛事', '600001817', false),
    new Ch('CCTV-6 电影', '600108442', false),
    new Ch('CCTV-7 国防军事', '600004092', false),
    new Ch('CCTV-8 电视剧', '600001803', true),
    new Ch('CCTV-9 纪录', '600004078', false),
    new Ch('CCTV-10 科教', '600001805', false),
    new Ch('CCTV-11 戏曲', '600001806', false),
    new Ch('CCTV-12 社会与法', '600001807', false),
    new Ch('CCTV-13 新闻', '600001811', false),
    new Ch('CCTV-14 少儿', '600001809', false),
    new Ch('CCTV-15 音乐', '600001815', false),
    new Ch('CCTV-16 奥林匹克', '600098637', false),
    new Ch('CCTV-16 4K', '600099502', false),
    new Ch('CCTV-17 农业农村', '600001810', false),
    new Ch('CCTV-4K 超高清', '600002264', false),
    new Ch('CCTV-8K 超高清', '600156816', false)
  ]),
  new Group('cgtn', 'CGTN', [
    new Ch('CGTN 主频道', '600014550', false),
    new Ch('CGTN 法语', '600084704', false),
    new Ch('CGTN 俄语', '600084758', false),
    new Ch('CGTN 阿拉伯语', '600084782', false),
    new Ch('CGTN 西班牙语', '600084744', false),
    new Ch('CGTN 外语纪录', '600084781', false)
  ]),
  new Group('satellite', '卫视', [
    new Ch('北京卫视', '600002309', false),
    new Ch('东方卫视', '600002483', false),
    new Ch('湖南卫视', '600002475', false),
    new Ch('江苏卫视', '600002521', false),
    new Ch('浙江卫视', '600002520', false),
    new Ch('安徽卫视', '600002532', false),
    new Ch('东南卫视', '600002484', false),
    new Ch('辽宁卫视', '600002505', false),
    new Ch('海南卫视', '600002506', false),
    new Ch('深圳卫视', '600002481', false),
    new Ch('广东卫视', '600002485', false),
    new Ch('江西卫视', '600002503', false),
    new Ch('广西卫视', '600002509', false),
    new Ch('湖北卫视', '600002508', false),
    new Ch('山东卫视', '600002513', false),
    new Ch('贵州卫视', '600002490', false),
    new Ch('四川卫视', '600002516', false),
    new Ch('河南卫视', '600002525', false),
    new Ch('河北卫视', '600002493', false),
    new Ch('重庆卫视', '600002531', false),
    new Ch('黑龙江卫视', '600002498', false)
  ]),
  new Group('premium', '数字', [
    new Ch('风云剧场', '600099658', true),
    new Ch('第一剧场', '600099655', true),
    new Ch('怀旧剧场', '600099620', true),
    new Ch('世界地理', '600099637', true),
    new Ch('风云音乐', '600099660', true),
    new Ch('兵器科技', '600099649', true),
    new Ch('风云足球', '600099636', true),
    new Ch('高尔夫·网球', '600099659', true),
    new Ch('女性时尚', '600099650', true),
    new Ch('央视文化精品', '600099653', true),
    new Ch('央视台球', '600099652', true),
    new Ch('电视指南', '600099656', true),
    new Ch('卫生健康', '600099651', true)
  ])
];

/** 按 pid 找台名（顶栏 / 遮罩 / 全屏条都要用） */
export function nameOf(pid: string): string {
  for (let i = 0; i < GROUPS.length; i++) {
    const g = GROUPS[i];
    for (let j = 0; j < g.list.length; j++) {
      if (g.list[j].pid === pid) return g.list[j].name;
    }
  }
  return '';
}

/** 默认播放的台（CCTV-6 电影，与 Android 版默认一致） */
export const DEFAULT_PID: string = '600108442';

/**
 * 扁平化的全台列表 —— 上一台 / 下一台就是在它上面挪一格。
 */
export function allChannels(): Ch[] {
  const out: Ch[] = [];
  for (let i = 0; i < GROUPS.length; i++) {
    const g = GROUPS[i];
    for (let j = 0; j < g.list.length; j++) out.push(g.list[j]);
  }
  return out;
}

/** 在全台列表里按 pid 定位，返回下标；找不到返回 -1 */
export function indexOfPid(pid: string): number {
  const all = allChannels();
  for (let i = 0; i < all.length; i++) {
    if (all[i].pid === pid) return i;
  }
  return -1;
}
