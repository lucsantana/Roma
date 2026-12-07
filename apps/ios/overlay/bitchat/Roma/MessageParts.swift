// SPDX-License-Identifier: GPL-3.0-or-later
import SwiftUI
#if os(iOS)
import UIKit
#endif

enum MessageParts {
    static func split(_ text: String, limit: Int, multiple: Bool) -> [String]? {
        guard !text.contains("\0"), limit > 0 else { return nil }
        if text.utf8.count <= limit { return [text] }
        let capacity = limit - 4 // All supported indices and totals are single digits.
        guard multiple, capacity > 0, text.utf8.count <= 5 * capacity else { return nil }
        var parts: [String] = []
        var part = ""
        var size = 0
        for character in text {
            let count = String(character).utf8.count
            guard count <= capacity else { return nil }
            if size + count > capacity { parts.append(part); part = ""; size = 0 }
            part.append(character)
            size += count
        }
        parts.append(part)
        guard parts.count <= 5 else { return nil }
        return parts.enumerated().map { "\($0.offset + 1)/\(parts.count) \($0.element)" }
    }

    static func fitsEdit(_ text: String, replacing previous: String, limit: Int, multiple: Bool) -> Bool {
        split(text, limit: limit, multiple: multiple) != nil ||
            (text.utf8.count < previous.utf8.count && split(previous, limit: limit, multiple: multiple) == nil)
    }

    static func counter(_ text: String, limit: Int, multiple: Bool) -> String {
        let count = text.utf8.count
        guard limit > 0 else { return "\(count) bytes · Bluetooth indisponível" }
        guard multiple else { return "\(count)/\(limit) bytes" }
        guard let parts = split(text, limit: limit, multiple: true) else { return "\(count) bytes · excede o limite" }
        return "\(count) bytes · \(parts.count)/5 partes"
    }
}

struct LimitedMessageField: View {
    @Binding var text: String
    var limit: Int
    var multiple: Bool
    var enabled = true
    @State private var editing = false

    var body: some View {
        #if os(iOS)
        ZStack(alignment: .leading) {
            if text.isEmpty && !editing { Text("Mensagem").foregroundStyle(.secondary).padding(.leading, 5).accessibilityHidden(true) }
            Editor(text: $text, editing: $editing, limit: limit, multiple: multiple, enabled: enabled)
        }
        #else
        TextField("Mensagem", text: Binding(get: { text }, set: {
            if MessageParts.fitsEdit($0, replacing: text, limit: limit, multiple: multiple) { text = $0 }
        }), axis: .vertical).lineLimit(1...4).disabled(!enabled)
        #endif
    }

    #if os(iOS)
    private struct Editor: UIViewRepresentable {
        @Binding var text: String
        @Binding var editing: Bool
        let limit: Int
        let multiple: Bool
        let enabled: Bool

        final class Coordinator: NSObject, UITextViewDelegate {
            var parent: Editor
            private var composing = false
            init(_ parent: Editor) { self.parent = parent }

            func textViewDidChange(_ view: UITextView) { commit(view) }
            func textViewDidBeginEditing(_ view: UITextView) { parent.editing = true }
            func textViewDidEndEditing(_ view: UITextView) { commit(view); parent.editing = false }

            func textViewDidChangeSelection(_ view: UITextView) {
                if view.markedTextRange != nil { composing = true }
                else if composing {
                    // Candidate selection may commit the marked range without changing the underlying string.
                    DispatchQueue.main.async { [weak self, weak view] in
                        guard let self, let view, self.composing else { return }
                        self.commit(view)
                    }
                }
            }

            private func commit(_ view: UITextView) {
                guard view.markedTextRange == nil else { composing = true; return }
                composing = false
                guard view.text != parent.text else { return }
                if MessageParts.fitsEdit(view.text, replacing: parent.text, limit: parent.limit, multiple: parent.multiple) {
                    parent.text = view.text
                } else {
                    view.text = parent.text
                    UIAccessibility.post(notification: .announcement, argument: "Limite da mensagem atingido")
                }
            }
        }

        func makeCoordinator() -> Coordinator { Coordinator(self) }

        func makeUIView(context: Context) -> UITextView {
            let view = UITextView()
            view.delegate = context.coordinator
            view.backgroundColor = .clear
            view.font = .preferredFont(forTextStyle: .body)
            view.adjustsFontForContentSizeCategory = true
            view.accessibilityLabel = "Mensagem"
            view.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
            return view
        }

        func updateUIView(_ view: UITextView, context: Context) {
            context.coordinator.parent = self
            view.isEditable = enabled
            if view.markedTextRange == nil, view.text != text { view.text = text }
        }

        func sizeThatFits(_ proposal: ProposedViewSize, uiView: UITextView, context: Context) -> CGSize? {
            guard let width = proposal.width, width > 0 else { return nil }
            let height = uiView.sizeThatFits(CGSize(width: width, height: .greatestFiniteMagnitude)).height
            let line = uiView.font?.lineHeight ?? 22
            return CGSize(width: width, height: max(44, min(height, 4 * line + 16)))
        }
    }
    #endif
}
