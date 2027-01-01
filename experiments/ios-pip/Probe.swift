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

/// Use a separate backing layer to keep player and sample results independent.
final class StillView: UIView {
    override class var layerClass: AnyClass { AVSampleBufferDisplayLayer.self }
    var display: AVSampleBufferDisplayLayer { layer as! AVSampleBufferDisplayLayer }
}

/// Store observable delegate events so CI can distinguish an actual PiP start from a compiled-only result.
final class ProbeController: UIViewController, AVPictureInPictureControllerDelegate, AVPictureInPictureSampleBufferPlaybackDelegate {
    private let still = StillView()
    private var direct = !ProcessInfo.processInfo.arguments.contains("--movie")
    private var paused = false
    private var page = 1
    private let switcher = UIButton(type: .system)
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
        title.text = direct ? "Static sample • PiP" : "Looping MP4 • PiP"
        switcher.setTitle(direct ? "Test MP4" : "Test static sample", for: .normal)
        switcher.addTarget(self, action: #selector(changeMode), for: .touchUpInside)
        let surface: UIView = direct ? still : video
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
        let stack = UIStackView(arrangedSubviews: [title, surface, pages, button, switcher, status])
        stack.axis = .vertical
        stack.spacing = 16
        stack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stack)
        let safe = view.safeAreaLayoutGuide
        NSLayoutConstraint.activate([
            stack.topAnchor.constraint(equalTo: safe.topAnchor, constant: 20),
            stack.leadingAnchor.constraint(equalTo: safe.leadingAnchor, constant: 16),
            stack.trailingAnchor.constraint(equalTo: safe.trailingAnchor, constant: -16),
            surface.heightAnchor.constraint(equalTo: surface.widthAnchor, multiplier: 0.5625)
        ])
        record("app-launched")
        record(direct ? "mode-sample" : "mode-movie")
        if direct {
            configure(nil)
            return
        }
        switcher.isEnabled = false
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("reference-pip-fixture.mp4")
        fixture = url
        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            do {
                try FixtureMovie.write(to: url)
                DispatchQueue.main.async { [weak self] in self?.configure(url) }
            } catch {
                DispatchQueue.main.async { [weak self] in self?.switcher.isEnabled = true; self?.record("fixture-error: \(error.localizedDescription)") }
            }
        }
    }

    /// Load the two still frames as a real, looping video using only public AVKit APIs.
    private func configure(_ url: URL?) {
        switcher.isEnabled = true
        do {
            try AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
            try AVAudioSession.sharedInstance().setActive(true)
        } catch {
            record("audio-session-error: \(error.localizedDescription)")
        }
        guard let url = url else {
            still.display.videoGravity = .resizeAspect
            if #available(iOS 17.4, *) {
                frameObservation = still.display.observe(\.isReadyForDisplay, options: [.initial, .new]) { [weak self] layer, _ in
                    guard layer.isReadyForDisplay else { return }
                    DispatchQueue.main.async { [weak self] in
                        guard let self = self, !self.displayedFrame else { return }
                        self.displayedFrame = true
                        self.record("fixture-frame-ready")
                        self.refreshAvailability()
                    }
                }
            } else {
                record("verify-first-frame-visually")
            }
            show(1)
            guard AVPictureInPictureController.isPictureInPictureSupported() else {
                record("pip-unsupported")
                return
            }
            let source = AVPictureInPictureController.ContentSource(sampleBufferDisplayLayer: still.display, playbackDelegate: self)
            let controller = AVPictureInPictureController(contentSource: source)
            controller.requiresLinearPlayback = true
            monitor(controller)
            return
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
        monitor(controller)
    }

    /// Observe AVKit availability separately from the first rendered frame.
    private func monitor(_ controller: AVPictureInPictureController) {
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

    /// Older iOS versions need visual inspection because readiness KVO is unavailable.
    private var frameEligible: Bool {
        if #available(iOS 17.4, *) { return !direct || displayedFrame }
        return true
    }

    /// Enable only when the system reports a real PiP-capable presentation.
    private func refreshAvailability() {
        guard let pip = pip else { return }
        button.isEnabled = (pip.isPictureInPicturePossible && frameEligible) || pip.isPictureInPictureActive
        if pip.isPictureInPicturePossible && frameEligible {
            record("pip-possible")
            if probing && !requested { togglePiP() }
        }
    }

    /// Request normal system PiP; the delegate, not the request itself, determines success.
    @objc private func togglePiP() {
        guard let pip = pip else { return }
        if pip.isPictureInPictureActive { pip.stopPictureInPicture(); return }
        guard pip.isPictureInPicturePossible else { return }
        switcher.isEnabled = false
        requested = true
        record("pip-start-requested")
        pip.startPictureInPicture()
    }

    /// Recreate the probe only after PiP stops to release the previous media source.
    @objc private func changeMode() {
        guard pip?.isPictureInPictureActive != true else { return }
        player?.pause()
        let next = ProbeController()
        next.direct = !direct
        view.window?.rootViewController = next
    }

    /// Submit one immediate frame per selection, without a timer or a temporary movie.
    private func show(_ number: Int) {
        do {
            let pixels = try FixtureMovie.frame(page: number, width: 640, height: 360)
            var format: CMVideoFormatDescription?
            let result = CMVideoFormatDescriptionCreateForImageBuffer(allocator: kCFAllocatorDefault,
                imageBuffer: pixels, formatDescriptionOut: &format)
            guard result == noErr, let format = format else { record("format-error \(result)"); return }
            var timing = CMSampleTimingInfo(duration: .invalid,
                presentationTimeStamp: CMClockGetTime(CMClockGetHostTimeClock()), decodeTimeStamp: .invalid)
            var sample: CMSampleBuffer?
            let code = CMSampleBufferCreateReadyWithImageBuffer(allocator: kCFAllocatorDefault,
                imageBuffer: pixels, formatDescription: format, sampleTiming: &timing, sampleBufferOut: &sample)
            guard code == noErr, let sample = sample else { record("sample-error \(code)"); return }
            guard let attachments = CMSampleBufferGetSampleAttachmentsArray(sample, createIfNecessary: true),
                  let flags = (attachments as NSArray).firstObject as? NSMutableDictionary else {
                record("sample-attachment-error")
                return
            }
            flags[kCMSampleAttachmentKey_DisplayImmediately] = true
            still.display.enqueue(sample)
            page = number
            record("sample-enqueued-\(number)")
        } catch { record("sample-error \(error)") }
    }

    /// A static live source has no seekable timeline.
    func pictureInPictureControllerTimeRangeForPlayback(_ controller: AVPictureInPictureController) -> CMTimeRange {
        CMTimeRange(start: .zero, duration: .positiveInfinity)
    }

    /// Reflect system playback controls without advancing the selected page.
    func pictureInPictureControllerIsPlaybackPaused(_ controller: AVPictureInPictureController) -> Bool { paused }

    /// Resubmit the current page when resuming playback.
    func pictureInPictureController(_ controller: AVPictureInPictureController, setPlaying playing: Bool) {
        paused = !playing
        if playing { show(page) }
        controller.invalidatePlaybackState()
    }

    /// Record the requested size to distinguish transitions from actual visual evidence.
    func pictureInPictureController(_ controller: AVPictureInPictureController, didTransitionToRenderSize size: CMVideoDimensions) {
        record("render-size \(size.width)x\(size.height)")
        if size.width > 0 && !paused { show(page) }
    }

    /// Finish unsupported skips immediately.
    func pictureInPictureController(_ controller: AVPictureInPictureController, skipByInterval interval: CMTime,
                                    completion: @escaping () -> Void) {
        completion()
    }

    /// Seek to the corresponding still-image segment in the video.
    @objc private func pageOne() { if direct { show(1) } else { player?.seek(to: .zero) } }
    @objc private func pageTwo() { if direct { show(2) } else { player?.seek(to: CMTime(seconds: 15, preferredTimescale: 600)) } }

    func pictureInPictureControllerDidStartPictureInPicture(_ controller: AVPictureInPictureController) {
        record("pip-did-start")
        button.setTitle("Stop Picture in Picture", for: .normal)
    }
    func pictureInPictureController(_ controller: AVPictureInPictureController, failedToStartPictureInPictureWithError error: Error) {
        switcher.isEnabled = true
        record("pip-start-failed: \(error.localizedDescription)")
    }
    func pictureInPictureControllerDidStopPictureInPicture(_ controller: AVPictureInPictureController) {
        switcher.isEnabled = true
        record("pip-did-stop")
        button.setTitle("Start Picture in Picture", for: .normal)
    }

    /// Write local evidence only; no network, user images, credentials or personal information.
    private func record(_ event: String) {
        events.append(event)
        status.text = events.suffix(5).joined(separator: "\n")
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
    static func frame(page: Int, width: Int, height: Int) throws -> CVPixelBuffer {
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
