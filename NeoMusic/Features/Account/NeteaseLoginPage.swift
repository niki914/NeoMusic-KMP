import CoreImage.CIFilterBuiltins
import SwiftUI
import UIKit

private let qrTileSize: CGFloat = 232
private let qrTilePadding: CGFloat = 14
private let qrImageSize: CGFloat = 204
private let qrSuccessDismissMillis = 900
private let qrOverlayContentColor = Color(red: 0x1C / 255.0, green: 0x1B / 255.0, blue: 0x1F / 255.0)
private let qrOverlayScrimColor = Color.white.opacity(0.92)

struct NeteaseLoginPage: View {
    let account: NeteaseAccount
    var onClose: (() -> Void)? = nil
    let completed: () -> Void

    @Environment(\.scenePhase) private var scenePhase
    @State private var hasCompleted = false
    @State private var cachedQrURL: String?
    @State private var cachedQrImage: UIImage?

    private var qrState: NeteaseAccount.QRLoginState {
        account.qrLogin
    }

    private var isConfirmingOrAuthenticating: Bool {
        qrState.phase == .confirming || account.isAuthenticating
    }

    var body: some View {
        VStack(spacing: 0) {
            Spacer(minLength: 24)

            qrTile

            Spacer().frame(height: 20)

            qrStatusText

            Spacer(minLength: 24)
        }
        .padding(.horizontal, 24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .navigationTitle("扫码登录")
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(onClose != nil)
        .interactiveDismissDisabled(isConfirmingOrAuthenticating)
        .toolbar {
            if let onClose {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭", systemImage: "xmark", role: .close, action: onClose)
                        .disabled(isConfirmingOrAuthenticating)
                        .accessibilityIdentifier("account.login.close")
                }
            }
        }
        .onAppear {
            updateQrImageIfNeeded(for: qrState.qrURL)
            account.startQrLogin()
        }
        .onDisappear {
            account.cancelQrLogin()
        }
        .onChange(of: qrState.qrURL) { _, newURL in
            updateQrImageIfNeeded(for: newURL)
        }
        .onChange(of: scenePhase) { _, newPhase in
            if newPhase == .active, qrState.phase == .failed {
                account.retryQrLogin()
            }
        }
        .task(id: qrState.phase) {
            guard qrState.phase == .confirmed else { return }
            try? await Task.sleep(for: .milliseconds(qrSuccessDismissMillis))
            guard !Task.isCancelled else { return }
            finishCompletion()
        }
    }

    @ViewBuilder
    private var qrTile: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .fill(Color.white)
                .shadow(color: Color.black.opacity(0.08), radius: 10, y: 4)

            if let qrImage = cachedQrImage, qrState.qrURL != nil {
                Image(uiImage: qrImage)
                    .interpolation(.none)
                    .resizable()
                    .scaledToFit()
                    .frame(width: qrImageSize, height: qrImageSize)
                    .padding(qrTilePadding)
                    .accessibilityLabel("网易云音乐登录二维码")
                    .accessibilityIdentifier("account.login.qrImage")
            } else if qrState.phase != .failed {
                VStack(spacing: 12) {
                    ProgressView()
                        .tint(qrOverlayContentColor)
                    Text("正在获取二维码…")
                        .font(.footnote)
                        .foregroundStyle(qrOverlayContentColor.opacity(0.7))
                }
                .padding(qrTilePadding)
            }

            if showsOverlay {
                qrOverlay
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(qrOverlayScrimColor)
                    .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            }
        }
        .frame(width: qrTileSize, height: qrTileSize)
    }

    private var showsOverlay: Bool {
        switch qrState.phase {
        case .expired, .scanned, .confirming, .confirmed, .failed:
            true
        case .idle, .loading, .waiting:
            false
        }
    }

    @ViewBuilder
    private var qrOverlay: some View {
        switch qrState.phase {
        case .expired:
            Button("点击刷新") {
                account.refreshQrLogin()
            }
            .buttonStyle(.borderedProminent)
            .accessibilityIdentifier("account.login.qrRefresh")

        case .scanned:
            VStack(spacing: 10) {
                Image(systemName: "checkmark.circle.fill")
                    .font(.title2)
                    .foregroundStyle(qrOverlayContentColor)
                Text("扫码成功\n请在手机上确认")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(qrOverlayContentColor)
                    .multilineTextAlignment(.center)
            }
            .padding(16)

        case .confirming:
            VStack(spacing: 10) {
                ProgressView()
                    .tint(qrOverlayContentColor)
                Text("正在登录…")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(qrOverlayContentColor)
            }
            .padding(16)

        case .confirmed:
            VStack(spacing: 10) {
                Image(systemName: "checkmark.circle.fill")
                    .font(.title)
                    .foregroundStyle(.green)
                Text("登录成功")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(qrOverlayContentColor)
            }
            .padding(16)

        case .failed:
            VStack(spacing: 12) {
                Text(qrState.error ?? "获取二维码失败")
                    .font(.footnote)
                    .foregroundStyle(qrOverlayContentColor)
                    .multilineTextAlignment(.center)
                    .lineLimit(3)
                Button("重试") {
                    account.retryQrLogin()
                }
                .buttonStyle(.borderedProminent)
                .accessibilityIdentifier("account.login.qrRetry")
            }
            .padding(16)

        case .idle, .loading, .waiting:
            EmptyView()
        }
    }

    @ViewBuilder
    private var qrStatusText: some View {
        VStack(spacing: 6) {
            Text(primaryStatusText)
                .font(.subheadline.weight(.medium))
                .foregroundStyle(qrState.phase == .failed ? .red : .primary)
                .multilineTextAlignment(.center)
                .accessibilityIdentifier("account.login.qrStatus")

            if let secondaryStatusText {
                Text(secondaryStatusText)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .accessibilityIdentifier("account.login.qrSubtitle")
            }
        }
    }

    private var primaryStatusText: String {
        switch qrState.phase {
        case .waiting:
            "请使用「网易云音乐」App 扫描二维码"
        case .scanned:
            "已扫码，请在手机上确认"
        case .confirming:
            "已确认，正在登录…"
        case .expired:
            "二维码已过期"
        case .confirmed:
            "登录成功"
        case .loading, .idle:
            "正在获取二维码…"
        case .failed:
            "登录失败"
        }
    }

    private var secondaryStatusText: String? {
        if qrState.retrying {
            return "网络不稳定，正在重试…"
        }
        switch qrState.phase {
        case .waiting:
            return qrState.remainingSeconds > 0 ? "二维码 \(qrState.remainingSeconds) 秒后失效" : nil
        case .scanned:
            if let nickname = qrState.scannedNickname, !nickname.isEmpty {
                return nickname
            }
            return nil
        case .expired:
            return "请点击刷新重新获取"
        case .failed:
            return qrState.error
        case .idle, .loading, .confirming, .confirmed:
            return nil
        }
    }

    private func updateQrImageIfNeeded(for url: String?) {
        guard url != cachedQrURL else { return }
        cachedQrURL = url
        guard let url, !url.isEmpty else {
            cachedQrImage = nil
            return
        }
        cachedQrImage = QRCodeRenderer.makeImage(from: url)
    }

    private func finishCompletion() {
        guard !hasCompleted else { return }
        hasCompleted = true
        completed()
    }
}

private enum QRCodeRenderer {
    private static let context = CIContext()

    static func makeImage(from text: String) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        filter.correctionLevel = "M"
        guard let outputImage = filter.outputImage else { return nil }
        let scale = max(1, floor(408 / max(outputImage.extent.width, 1)))
        let scaled = outputImage.transformed(by: CGAffineTransform(scaleX: scale, y: scale))
        guard let cgImage = context.createCGImage(scaled, from: scaled.extent) else { return nil }
        return UIImage(cgImage: cgImage)
    }
}
