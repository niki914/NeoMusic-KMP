enum NeteasePagination {
    struct Page<Item: Sendable>: Sendable {
        let items: [Item]
        let hasMore: Bool
        let advance: Int
    }
}
