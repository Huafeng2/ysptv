import UIKit
import AVFoundation

@main
final class AppDelegate: UIResponder, UIApplicationDelegate {

    var window: UIWindow?

    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        /*
         * 直播类是「锁屏/切后台也要能听」的场景，所以音频会话要在启动时就摆好：
         * .playback 让静音键拨下去也有声音，.moviePlayback 让系统按视频场景调音。
         * 少了这一步，iPhone 静音键一拨，画面在走、声音没了 —— 用户会以为是解码坏了。
         */
        do {
            try AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
            try AVAudioSession.sharedInstance().setActive(true)
        } catch {
            NSLog("audio session: \(error)")
        }

        let w = UIWindow(frame: UIScreen.main.bounds)
        w.backgroundColor = .black
        w.rootViewController = ViewController()
        w.makeKeyAndVisible()
        window = w
        return true
    }

    /// 站点自己会进全屏播放，界面要跟着转；竖屏也允许（手机竖着能看，横着更好）
    func application(_ application: UIApplication,
                     supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        return .allButUpsideDown
    }
}
