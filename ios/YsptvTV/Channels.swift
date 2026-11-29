import Foundation

/// 一路频道
struct Channel: Decodable {
    let name: String
    let pid: String
    let vip: Bool?
}

/// 一个分组（央视 / CGTN / 卫视 / 数字）
struct ChannelGroup: Decodable {
    let key: String
    let name: String
    let channels: [Channel]
}

private struct ChannelFile: Decodable {
    let groups: [ChannelGroup]
}

/*
 * 频道表跟着 App 一起打包，不联网取。
 *
 * 站点自己有频道接口，但那接口要带签名、还会随版本改字段；而央视的 pid 是稳定的 ——
 * 打包一份，冷启动第一屏就有内容，也不怕接口挂了白屏。
 * 数据源与安卓/Windows 端同一份 channels.json，加台改台只改一处。
 */
final class ChannelBook {

    let groups: [ChannelGroup]

    private init(groups: [ChannelGroup]) {
        self.groups = groups
    }

    static func load() -> ChannelBook {
        guard let url = Bundle.main.url(forResource: "channels", withExtension: "json"),
              let data = try? Data(contentsOf: url),
              let file = try? JSONDecoder().decode(ChannelFile.self, from: data),
              !file.groups.isEmpty else {
            /*
             * 兜底：万一资源没打进包（xcodegen 的 sources 少配了），至少让 App 能打开。
             * 只留央视三个最常看的，不给用户一个空白列表。
             */
            let fallback = [
                Channel(name: "CCTV-1 综合", pid: "600001859", vip: nil),
                Channel(name: "CCTV-5 体育", pid: "600001818", vip: nil),
                Channel(name: "CCTV-13 新闻", pid: "600001811", vip: nil)
            ]
            return ChannelBook(groups: [ChannelGroup(key: "cctv", name: "央视", channels: fallback)])
        }
        return ChannelBook(groups: file.groups)
    }

    var all: [Channel] { groups.flatMap { $0.channels } }

    func channel(pid: String) -> Channel? {
        return all.first { $0.pid == pid }
    }

    /// 上一台 / 下一台。到头就绕回去 —— 电视换台一圈到底，不该卡死。
    func neighbour(of pid: String, delta: Int) -> Channel? {
        let items = all
        guard !items.isEmpty, let i = items.firstIndex(where: { $0.pid == pid }) else {
            return items.first
        }
        let n = items.count
        let j = ((i + delta) % n + n) % n
        return items[j]
    }
}
