import UIKit
import AVKit
import AVFoundation
import CoreText
import CoreVideo

/// Minimal application that renders two synthetic reference pages with system video PiP.
@main
final class ProbeApp: UIResponder, UIApplicationDelegate {
    var window: UIWindow?
    func application(_ application: UIApplication, didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        let window = UIWindow(frame: UIScreen.main.bounds)
        window.rootViewController = ProbeController()
        window.makeKeyAndVisible()
        self.window = window
        return true
    }
}

/// Expose the actual video rendering layer, not a custom overlay window.
final class VideoView: UIView {
    override class var layerClass: AnyClass { AVPlayerLayer.self }
    var playerLayer: AVPlayerLayer { layer as! AVPlayerLayer }
}

/// Store observable delegate events so CI can distinguish an actual PiP start from a compiled-only result.
final class ProbeController: UIViewController, AVPictureInPictureControllerDelegate {
    private let video = VideoView()
    private let status = UILabel()
    private var button: UIButton!
    private var player: AVQueuePlayer?
    private var looper: AVPlayerLooper?
    private var pip: AVPictureInPictureController?
    private var observation: NSKeyValueObservation?
    private var frameObservation: NSKeyValueObservation?
    private var displayedFrame = false
    private var fixture: URL?
    private var events: [String] = []
    private let probing = ProcessInfo.processInfo.arguments.contains("--probe")
    private var requested = false

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .systemBackground
        let title = UILabel()
        title.text = "Reference image PiP — experiment"
        title.font = .preferredFont(forTextStyle: .title2)
        title.numberOfLines = 0
        status.numberOfLines = 0
        status.text = "Preparing synthetic pages…"
        video.playerLayer.videoGravity = .resizeAspect
        video.backgroundColor = .black
        button = UIButton(type: .system)
        button.setTitle("Start Picture in Picture", for: .normal)
        button.isEnabled = false
        button.addTarget(self, action: #selector(togglePiP), for: .touchUpInside)
        let first = UIButton(type: .system)
        first.setTitle("Page 1", for: .normal)
        first.addTarget(self, action: #selector(pageOne), for: .touchUpInside)
        let second = UIButton(type: .system)
        second.setTitle("Page 2", for: .normal)
        second.addTarget(self, action: #selector(pageTwo), for: .touchUpInside)
        let pages = UIStackView(arrangedSubviews: [first, second])
        pages.axis = .horizontal
        pages.distribution = .fillEqually
        let stack = UIStackView(arrangedSubviews: [title, video, pages, button, status])
        stack.axis = .vertical
        stack.spacing = 16
        stack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stack)
        let safe = view.safeAreaLayoutGuide
        NSLayoutConstraint.activate([
            stack.topAnchor.constraint(equalTo: safe.topAnchor, constant: 20),
            stack.leadingAnchor.constraint(equalTo: safe.leadingAnchor, constant: 16),
            stack.trailingAnchor.constraint(equalTo: safe.trailingAnchor, constant: -16),
            video.heightAnchor.constraint(equalTo: video.widthAnchor, multiplier: 0.5625)
        ])
        record("app-launched")
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("reference-pip-fixture.mp4")
        fixture = url
        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            do {
                try FixtureMovie.write(to: url)
                DispatchQueue.main.async { [weak self] in self?.configure(url) }
            } catch {
                DispatchQueue.main.async { [weak self] in self?.record("fixture-error: \(error.localizedDescription)") }
            }
        }
    }

    /// Load the two still frames as a real, looping video using only public AVKit APIs.
    private func configure(_ url: URL) {
        do {
            try AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
            try AVAudioSession.sharedInstance().setActive(true)
        } catch {
            record("audio-session-error: \(error.localizedDescription)")
        }
        let queue = AVQueuePlayer()
        player = queue
        looper = AVPlayerLooper(player: queue, templateItem: AVPlayerItem(url: url))
        video.playerLayer.player = queue
        frameObservation = video.playerLayer.observe(\.isReadyForDisplay, options: [.initial, .new]) { [weak self] layer, _ in
            if layer.isReadyForDisplay {
                DispatchQueue.main.async { [weak self] in
                    guard let self = self, !self.displayedFrame else { return }
                    self.displayedFrame = true
                    self.record("fixture-frame-ready")
                }
            }
        }
        queue.play()
        record("fixture-play-requested")
        guard AVPictureInPictureController.isPictureInPictureSupported(),
              let controller = AVPictureInPictureController(playerLayer: video.playerLayer) else {
            record("pip-unsupported"); return
        }
        pip = controller
        controller.delegate = self
        controller.canStartPictureInPictureAutomaticallyFromInline = true
        observation = controller.observe(\.isPictureInPicturePossible, options: [.initial, .new]) { [weak self] _, _ in
            DispatchQueue.main.async { [weak self] in self?.refreshAvailability() }
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + 12) { [weak self] in
            guard let self = self, self.probing, !self.requested else { return }
            self.record("pip-not-possible-within-timeout")
        }
    }

    /// Enable only when the system reports a real PiP-capable presentation.
    private func refreshAvailability() {
        guard let pip = pip else { return }
        button.isEnabled = pip.isPictureInPicturePossible || pip.isPictureInPictureActive
        if pip.isPictureInPicturePossible {
            record("pip-possible")
            if probing && !requested { togglePiP() }
        }
    }

    /// Request normal system PiP; the delegate, not the request itself, determines success.
    @objc private func togglePiP() {
        guard let pip = pip else { return }
        if pip.isPictureInPictureActive { pip.stopPictureInPicture(); return }
        guard pip.isPictureInPicturePossible else { return }
        requested = true
        record("pip-start-requested")
        pip.startPictureInPicture()
    }

    /// Seek to the corresponding still-image segment in the video.
    @objc private func pageOne() { player?.seek(to: .zero) }
    @objc private func pageTwo() { player?.seek(to: CMTime(seconds: 15, preferredTimescale: 600)) }

    func pictureInPictureControllerDidStartPictureInPicture(_ controller: AVPictureInPictureController) {
        record("pip-did-start")
        button.setTitle("Stop Picture in Picture", for: .normal)
    }
    func pictureInPictureController(_ controller: AVPictureInPictureController, failedToStartPictureInPictureWithError error: Error) {
        record("pip-start-failed: \(error.localizedDescription)")
    }
    func pictureInPictureControllerDidStopPictureInPicture(_ controller: AVPictureInPictureController) {
        record("pip-did-stop")
        button.setTitle("Start Picture in Picture", for: .normal)
    }

    /// Write local evidence only; no network, user images, credentials or personal information.
    private func record(_ event: String) {
        events.append(event)
        status.text = event
        let url = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("pip-probe.json")
        if let data = try? JSONEncoder().encode(events) { try? data.write(to: url, options: .atomic) }
        NSLog("PiP probe: %@", event)
    }

    deinit {
        observation?.invalidate()
        frameObservation?.invalidate()
        pip?.delegate = nil
        player?.pause()
        looper?.disableLooping()
        player?.removeAllItems()
    }
}

/// Generate a tiny, silent, local H.264 fixture from two original still reference pages.
enum FixtureMovie {
    static func write(to url: URL) throws {
        if FileManager.default.fileExists(atPath: url.path) { try FileManager.default.removeItem(at: url) }
        let writer = try AVAssetWriter(outputURL: url, fileType: .mp4)
        let width = 640, height = 360
        let input = AVAssetWriterInput(mediaType: .video, outputSettings: [
            AVVideoCodecKey: AVVideoCodecType.h264, AVVideoWidthKey: width, AVVideoHeightKey: height
        ])
        let adaptor = AVAssetWriterInputPixelBufferAdaptor(assetWriterInput: input, sourcePixelBufferAttributes: [
            kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA,
            kCVPixelBufferWidthKey as String: width, kCVPixelBufferHeightKey as String: height
        ])
        guard writer.canAdd(input) else { throw failure("Cannot add video input") }
        writer.add(input)
        guard writer.startWriting() else { throw writer.error ?? failure("Cannot start writer") }
        var complete = false
        defer { if !complete { writer.cancelWriting() } }
        writer.startSession(atSourceTime: .zero)
        for index in 0..<60 {
            let deadline = Date().addingTimeInterval(8)
            while !input.isReadyForMoreMediaData {
                guard writer.status == .writing, Date() < deadline else { throw writer.error ?? failure("Writer timed out") }
                Thread.sleep(forTimeInterval: 0.01)
            }
            let buffer = try frame(page: index < 30 ? 1 : 2, width: width, height: height)
            guard adaptor.append(buffer, withPresentationTime: CMTime(value: Int64(index), timescale: 2))
            else { throw writer.error ?? failure("Could not append frame") }
        }
        writer.endSession(atSourceTime: CMTime(value: 60, timescale: 2))
        input.markAsFinished()
        let finished = DispatchSemaphore(value: 0)
        writer.finishWriting { finished.signal() }
        guard finished.wait(timeout: .now() + 15) == .success, writer.status == .completed
        else { throw writer.error ?? failure("Could not finalize movie") }
        complete = true
    }

    /// Draw clear page numbers and distinct reference rows so screenshots reveal which page is displayed.
    private static func frame(page: Int, width: Int, height: Int) throws -> CVPixelBuffer {
        var pixelBuffer: CVPixelBuffer?
        let result = CVPixelBufferCreate(kCFAllocatorDefault, width, height, kCVPixelFormatType_32BGRA,
            [kCVPixelBufferCGImageCompatibilityKey as String: true, kCVPixelBufferCGBitmapContextCompatibilityKey as String: true] as CFDictionary, &pixelBuffer)
        guard result == kCVReturnSuccess, let buffer = pixelBuffer else { throw failure("Pixel buffer allocation failed") }
        CVPixelBufferLockBaseAddress(buffer, [])
        defer { CVPixelBufferUnlockBaseAddress(buffer, []) }
        guard let ctx = CGContext(data: CVPixelBufferGetBaseAddress(buffer), width: width, height: height,
            bitsPerComponent: 8, bytesPerRow: CVPixelBufferGetBytesPerRow(buffer), space: CGColorSpaceCreateDeviceRGB(),
            bitmapInfo: CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue)
        else { throw failure("Could not create drawing context") }
        ctx.setFillColor(CGColor(gray: 0.97, alpha: 1))
        ctx.fill(CGRect(x: 0, y: 0, width: width, height: height))
        ctx.setFillColor(page == 1 ? CGColor(red: 0.1, green: 0.36, blue: 0.27, alpha: 1) : CGColor(red: 0.2, green: 0.3, blue: 0.6, alpha: 1))
        ctx.fill(CGRect(x: 0, y: 270, width: width, height: 90))
        draw("REFERENCE  •  PAGE \(page) / 2", y: 303, size: 30, color: CGColor(gray: 1, alpha: 1), ctx: ctx)
        for row in 0..<5 {
            let step = (page - 1) * 5 + row + 1
            draw("Step \(step)    Sample reference information", y: CGFloat(230 - row * 45), size: 24, color: CGColor(gray: 0.15, alpha: 1), ctx: ctx)
        }
        return buffer
    }

    private static func draw(_ text: String, y: CGFloat, size: CGFloat, color: CGColor, ctx: CGContext) {
        let attrs: [NSAttributedString.Key: Any] = [
            NSAttributedString.Key(kCTFontAttributeName as String): CTFontCreateWithName("Helvetica" as CFString, size, nil),
            NSAttributedString.Key(kCTForegroundColorAttributeName as String): color
        ]
        ctx.textPosition = CGPoint(x: 25, y: y)
        CTLineDraw(CTLineCreateWithAttributedString(NSAttributedString(string: text, attributes: attrs) as CFAttributedString), ctx)
    }

    private static func failure(_ message: String) -> NSError {
        NSError(domain: "ImageOverlayPiPProbe", code: 1, userInfo: [NSLocalizedDescriptionKey: message])
    }
}
