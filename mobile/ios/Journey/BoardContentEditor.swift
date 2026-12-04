import SwiftUI

struct BoardContentEditor: View {
  @Environment(\.dismiss) private var dismiss
  @ObservedObject var session: BoardEditSession
  let item: JSON
  @State private var content: JSON
  @State private var newTodo = ""
  @FocusState private var textFocused: Bool

  init(session: BoardEditSession, item: JSON) {
    self.session = session
    self.item = item
    _content = State(initialValue: item["content"])
  }

  private var type: String { content["type"].string }
  private var title: String {
    switch type {
    case "todo": "编辑清单"
    case "section": "重命名分区"
    default: "编辑文字"
    }
  }

  var body: some View {
    NavigationStack {
      Group {
        if type == "todo" { todoEditor }
        else if type == "section" {
          Form {
            TextField("分区名称", text: field("title", limit: 40))
              .accessibilityIdentifier("board.editor.title").focused($textFocused)
          }
        } else {
          TextEditor(text: field("text", limit: 500))
            .padding(12).focused($textFocused)
            .accessibilityLabel(type == "note" ? "便签文字" : "文字")
            .accessibilityIdentifier("board.editor.text")
        }
      }
      .navigationTitle(title)
      .navigationBarTitleDisplayMode(.inline)
      .toolbar {
        ToolbarItem(placement: .confirmationAction) {
          Button("完成") {
            Task {
              let saved = BoardEditContent.committedContent(content, original: item["content"])
              await session.commitContent(item.id, content: saved)
              session.editingItem = nil
              dismiss()
            }
          }.accessibilityIdentifier("board.editor.save")
        }
        if type == "todo" {
          ToolbarItem(placement: .topBarLeading) { EditButton().accessibilityLabel("调整待办顺序") }
        }
      }
      .task { textFocused = true }
    }
    .presentationDetents([.medium, .large])
    .onDisappear {
      // Swiping a system sheet down ends editing and saves the draft as well.
      let saved = BoardEditContent.committedContent(content, original: item["content"])
      Task { await session.commitContent(item.id, content: saved) }
    }
  }

  private var todoEditor: some View {
    List {
      Section {
        TextField("清单标题", text: field("title", limit: 40))
          .accessibilityIdentifier("board.editor.title")
      }
      Section {
        ForEach(content["items"].array) { row in
          HStack {
            Button {
              updateRow(row.id) { $0["done"] = .bool(!row["done"].bool) }
            } label: {
              Image(systemName: row["done"].bool ? "checkmark.circle.fill" : "circle")
            }
            .buttonStyle(.borderless)
            .accessibilityLabel(row["done"].bool ? "标为未完成" : "标为已完成")
            .accessibilityIdentifier("board.editor.todo.done." + row.id)
            TextField("待办事项", text: rowText(row.id))
              .accessibilityIdentifier("board.editor.todo.text." + row.id)
            Button("删除", systemImage: "minus.circle", role: .destructive) {
              content["items"] = .array(content["items"].array.filter { $0.id != row.id })
            }.labelStyle(.iconOnly).buttonStyle(.borderless)
              .accessibilityLabel("删除 \(row["text"].string)")
              .accessibilityIdentifier("board.editor.todo.remove." + row.id)
          }
        }
        .onMove { source, destination in
          var rows = content["items"].array
          rows.move(fromOffsets: source, toOffset: destination)
          content["items"] = .array(rows)
        }
      }
      if content["items"].array.count < 60 {
        Section {
          HStack {
            TextField("添加一项", text: $newTodo)
              .onChange(of: newTodo) { _, value in newTodo = BoardEditContent.limited(value, to: 120) }
              .onSubmit(addTodo)
              .accessibilityIdentifier("board.editor.todo.new")
            Button("添加", systemImage: "plus", action: addTodo)
              .labelStyle(.iconOnly)
              .disabled(newTodo.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
              .accessibilityIdentifier("board.editor.todo.add")
          }
        }
      }
    }
  }

  private func addTodo() {
    let text = BoardEditContent.limited(newTodo.trimmingCharacters(in: .whitespacesAndNewlines), to: 120)
    guard !text.isEmpty, content["items"].array.count < 60 else { return }
    content["items"] = .array(content["items"].array + [.object([
      "id": .string(UUID().uuidString.lowercased()), "text": .string(text), "done": .bool(false),
    ])])
    newTodo = ""
  }

  private func field(_ key: String, limit: Int) -> Binding<String> {
    Binding(get: { content[key].string }, set: { content[key] = .string(BoardEditContent.limited($0, to: limit)) })
  }

  private func rowText(_ id: String) -> Binding<String> {
    Binding(get: { content["items"].array.first { $0.id == id }?["text"].string ?? "" },
            set: { value in updateRow(id) { $0["text"] = .string(BoardEditContent.limited(value, to: 120)) } })
  }

  private func updateRow(_ id: String, edit: (inout JSON) -> Void) {
    content["items"] = .array(content["items"].array.map { row in
      guard row.id == id else { return row }
      var value = row
      edit(&value)
      return value
    })
  }
}
