package io.github.ctrl0477.habi.domain

object ConditionLoops {
    /** Whether making [todoId] wait for [requiredId] would leave to-dos waiting on each other forever. */
    fun wouldLoop(todoId: String, requiredId: String, todos: List<Todo>): Boolean {
        val requirements = todos.associate { todo ->
            todo.id to todo.conditions.filterIsInstance<Condition.TodoDone>().map { it.todoId }
        }
        val seen = mutableSetOf<String>()
        val queue = ArrayDeque(listOf(requiredId))
        while (queue.isNotEmpty()) {
            val id = queue.removeFirst()
            if (id == todoId) return true
            if (seen.add(id)) queue += requirements[id].orEmpty()
        }
        return false
    }
}
