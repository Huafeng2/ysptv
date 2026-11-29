import UIKit

/*
 * 换台面板。
 *
 * 为什么不用系统的 present 动画：那套是从底部推上来，横屏看直播时会把画面整个盖住，
 * 用户分不清是换台还是离开了播放页。这里只从右边滑一块窄板，画面还留着左边一多半 ——
 * 「选台」这个动作不该打断「正在看」这件事。
 *
 * 视觉沿用外壳的暗色体系：底 #0B0E13，当前台与焦点用琥珀 #FFB020，
 * 其余一律退到灰阶里，扫一眼只看见三样东西：组名、台名、正在看的是哪个。
 */
final class ChannelPanelController: UIViewController {

    private let book: ChannelBook
    private let currentPid: String
    private let onPick: (Channel) -> Void

    private let dim = UIView()
    private let panel = UIView()
    private let table = UITableView(frame: .zero, style: .plain)
    private let titleLabel = UILabel()
    private let closeButton = UIButton(type: .system)

    private let C_INK = UIColor(red: 0.043, green: 0.055, blue: 0.075, alpha: 1)      // #0B0E13
    private let C_SLATE = UIColor(red: 0.071, green: 0.094, blue: 0.125, alpha: 1)    // #121820
    private let C_AMBER = UIColor(red: 1.0, green: 0.69, blue: 0.125, alpha: 1)       // #FFB020
    private let C_TEXT = UIColor(red: 0.918, green: 0.933, blue: 0.961, alpha: 1)
    private let C_DIM = UIColor(red: 0.420, green: 0.455, blue: 0.518, alpha: 1)      // #6B7484

    private var panelLeading: NSLayoutConstraint!
    private var panelWidth: NSLayoutConstraint!
    private var didAnimateIn = false
    private var pendingScroll: IndexPath?

    init(book: ChannelBook, currentPid: String, onPick: @escaping (Channel) -> Void) {
        self.book = book
        self.currentPid = currentPid
        self.onPick = onPick
        super.init(nibName: nil, bundle: nil)
        modalPresentationStyle = .overFullScreen
        modalTransitionStyle = .crossDissolve
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .clear
        buildDim()
        buildPanel()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        /*
         * 宽度要跟着屏幕走（横屏 360、竖屏收到屏幕的 68%），但 panel 是 Auto Layout 管的，
         * 这里只能改约束常量 —— 改 frame 会被下一次布局覆盖掉，还附送一堆约束警告。
         */
        let wide = min(360, view.bounds.width * 0.68)
        if abs(panelWidth.constant - wide) > 0.5 {
            panelWidth.constant = wide
        }
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        if let ip = pendingScroll {
            pendingScroll = nil
            table.layoutIfNeeded()
            table.scrollToRow(at: ip, at: .middle, animated: false)
        }
        guard !didAnimateIn else { return }
        didAnimateIn = true
        panelLeading.constant = 0
        UIView.animate(withDuration: 0.26, delay: 0,
                       usingSpringWithDamping: 0.92, initialSpringVelocity: 0.4,
                       options: [.curveEaseOut]) {
            self.dim.alpha = 1
            self.view.layoutIfNeeded()
        }
    }

    override var prefersStatusBarHidden: Bool { true }
    override var preferredScreenEdgesDeferringSystemGestures: UIRectEdge { .all }

    // MARK: - 视图搭建

    private func buildDim() {
        dim.backgroundColor = UIColor.black.withAlphaComponent(0.46)
        dim.alpha = 0
        dim.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(dim)
        NSLayoutConstraint.activate([
            dim.topAnchor.constraint(equalTo: view.topAnchor),
            dim.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            dim.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            dim.trailingAnchor.constraint(equalTo: view.trailingAnchor)
        ])
        dim.addGestureRecognizer(UITapGestureRecognizer(target: self, action: #selector(dismissSelf)))
    }

    private func buildPanel() {
        panel.backgroundColor = C_INK.withAlphaComponent(0.985)
        panel.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(panel)

        panel.trailingAnchor.constraint(equalTo: view.trailingAnchor).isActive = true
        panel.topAnchor.constraint(equalTo: view.topAnchor).isActive = true
        panel.bottomAnchor.constraint(equalTo: view.bottomAnchor).isActive = true
        panelWidth = panel.widthAnchor.constraint(equalToConstant: 340)
        panelWidth.isActive = true
        panelLeading = panel.leadingAnchor.constraint(equalTo: view.trailingAnchor)
        panelLeading.isActive = true

        // 左侧一道极细的分隔，让面板和画面之间有边界，不靠阴影
        let edge = UIView()
        edge.backgroundColor = UIColor.white.withAlphaComponent(0.07)
        edge.translatesAutoresizingMaskIntoConstraints = false
        panel.addSubview(edge)

        titleLabel.text = "频道"
        titleLabel.textColor = C_TEXT
        titleLabel.font = .systemFont(ofSize: 19, weight: .semibold)
        titleLabel.translatesAutoresizingMaskIntoConstraints = false
        panel.addSubview(titleLabel)

        closeButton.setImage(UIImage(systemName: "xmark"), for: .normal)
        closeButton.tintColor = C_DIM
        closeButton.addTarget(self, action: #selector(dismissSelf), for: .touchUpInside)
        closeButton.translatesAutoresizingMaskIntoConstraints = false
        panel.addSubview(closeButton)

        table.backgroundColor = .clear
        table.separatorStyle = .none
        table.showsVerticalScrollIndicator = false
        table.contentInset = UIEdgeInsets(top: 4, left: 0, bottom: 28, right: 0)
        table.dataSource = self
        table.delegate = self
        table.register(ChannelCell.self, forCellReuseIdentifier: "ch")
        table.translatesAutoresizingMaskIntoConstraints = false
        panel.addSubview(table)

        NSLayoutConstraint.activate([
            edge.leadingAnchor.constraint(equalTo: panel.leadingAnchor),
            edge.topAnchor.constraint(equalTo: panel.topAnchor),
            edge.bottomAnchor.constraint(equalTo: panel.bottomAnchor),
            edge.widthAnchor.constraint(equalToConstant: 0.5),

            titleLabel.leadingAnchor.constraint(equalTo: panel.leadingAnchor, constant: 20),
            titleLabel.topAnchor.constraint(equalTo: panel.safeAreaLayoutGuide.topAnchor, constant: 18),

            closeButton.centerYAnchor.constraint(equalTo: titleLabel.centerYAnchor),
            closeButton.trailingAnchor.constraint(equalTo: panel.trailingAnchor, constant: -16),
            closeButton.widthAnchor.constraint(equalToConstant: 40),
            closeButton.heightAnchor.constraint(equalToConstant: 40),

            table.leadingAnchor.constraint(equalTo: panel.leadingAnchor),
            table.trailingAnchor.constraint(equalTo: panel.trailingAnchor),
            table.topAnchor.constraint(equalTo: titleLabel.bottomAnchor, constant: 14),
            table.bottomAnchor.constraint(equalTo: panel.safeAreaLayoutGuide.bottomAnchor)
        ])

        // 打开时直接滚到当前台，别让用户在一长串里找自己。
        // 必须等列表真的完成布局再滚，否则那次 scrollToRow 会落在空白的 contentSize 上。
        if let g = book.groups.firstIndex(where: { $0.channels.contains { $0.pid == currentPid } }),
           let r = book.groups[g].channels.firstIndex(where: { $0.pid == currentPid }) {
            pendingScroll = IndexPath(row: r, section: g)
        }
    }

    @objc private func dismissSelf() {
        panelLeading.constant = max(panel.bounds.width, 320)
        UIView.animate(withDuration: 0.2, animations: {
            self.dim.alpha = 0
            self.view.layoutIfNeeded()
        }, completion: { _ in
            self.dismiss(animated: false)
        })
    }
}

// MARK: - 列表

extension ChannelPanelController: UITableViewDataSource, UITableViewDelegate {

    func numberOfSections(in tableView: UITableView) -> Int { book.groups.count }

    func tableView(_ tableView: UITableView, numberOfRowsInSection section: Int) -> Int {
        return book.groups[section].channels.count
    }

    func tableView(_ tableView: UITableView, viewForHeaderInSection section: Int) -> UIView? {
        let wrap = UIView()
        wrap.backgroundColor = .clear
        let label = UILabel()
        label.text = book.groups[section].name
        label.textColor = C_DIM
        label.font = .systemFont(ofSize: 12, weight: .medium)
        label.translatesAutoresizingMaskIntoConstraints = false
        wrap.addSubview(label)
        NSLayoutConstraint.activate([
            label.leadingAnchor.constraint(equalTo: wrap.leadingAnchor, constant: 20),
            label.bottomAnchor.constraint(equalTo: wrap.bottomAnchor, constant: -6)
        ])
        return wrap
    }

    func tableView(_ tableView: UITableView, heightForHeaderInSection section: Int) -> CGFloat { 34 }

    func tableView(_ tableView: UITableView, heightForRowAt indexPath: IndexPath) -> CGFloat { 52 }

    func tableView(_ tableView: UITableView, cellForRowAt indexPath: IndexPath) -> UITableViewCell {
        let cell = tableView.dequeueReusableCell(withIdentifier: "ch", for: indexPath) as! ChannelCell
        let ch = book.groups[indexPath.section].channels[indexPath.row]
        cell.configure(ch, isCurrent: ch.pid == currentPid,
                       amber: C_AMBER, text: C_TEXT, dim: C_DIM, slate: C_SLATE)
        return cell
    }

    func tableView(_ tableView: UITableView, didSelectRowAt indexPath: IndexPath) {
        tableView.deselectRow(at: indexPath, animated: false)
        let ch = book.groups[indexPath.section].channels[indexPath.row]
        onPick(ch)
        dismissSelf()
    }
}

// MARK: - 单元格

private final class ChannelCell: UITableViewCell {

    private let name = UILabel()
    private let tag = UILabel()
    private let marker = UIView()

    override init(style: UITableViewCell.CellStyle, reuseIdentifier: String?) {
        super.init(style: style, reuseIdentifier: reuseIdentifier)
        backgroundColor = .clear
        selectionStyle = .none

        marker.translatesAutoresizingMaskIntoConstraints = false
        marker.layer.cornerRadius = 1.5
        contentView.addSubview(marker)

        name.font = .systemFont(ofSize: 17, weight: .regular)
        name.translatesAutoresizingMaskIntoConstraints = false
        contentView.addSubview(name)

        tag.font = .systemFont(ofSize: 10, weight: .semibold)
        tag.textAlignment = .center
        tag.layer.cornerRadius = 4
        tag.layer.masksToBounds = true
        tag.translatesAutoresizingMaskIntoConstraints = false
        contentView.addSubview(tag)

        NSLayoutConstraint.activate([
            marker.leadingAnchor.constraint(equalTo: contentView.leadingAnchor, constant: 0),
            marker.centerYAnchor.constraint(equalTo: contentView.centerYAnchor),
            marker.widthAnchor.constraint(equalToConstant: 3),
            marker.heightAnchor.constraint(equalToConstant: 22),

            name.leadingAnchor.constraint(equalTo: contentView.leadingAnchor, constant: 20),
            name.centerYAnchor.constraint(equalTo: contentView.centerYAnchor),
            name.trailingAnchor.constraint(lessThanOrEqualTo: tag.leadingAnchor, constant: -10),

            tag.trailingAnchor.constraint(equalTo: contentView.trailingAnchor, constant: -20),
            tag.centerYAnchor.constraint(equalTo: contentView.centerYAnchor),
            tag.widthAnchor.constraint(equalToConstant: 34),
            tag.heightAnchor.constraint(equalToConstant: 18)
        ])
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) has not been implemented") }

    func configure(_ ch: Channel, isCurrent: Bool,
                   amber: UIColor, text: UIColor, dim: UIColor, slate: UIColor) {
        name.text = ch.name
        name.textColor = isCurrent ? amber : text
        name.font = .systemFont(ofSize: 17, weight: isCurrent ? .semibold : .regular)
        marker.backgroundColor = isCurrent ? amber : .clear

        if ch.vip == true {
            tag.isHidden = false
            tag.text = "VIP"
            tag.textColor = amber
            tag.backgroundColor = amber.withAlphaComponent(0.14)
        } else {
            tag.isHidden = true
            tag.text = nil
        }
        contentView.backgroundColor = isCurrent ? slate.withAlphaComponent(0.55) : .clear
    }
}
