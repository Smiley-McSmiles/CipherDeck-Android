package org.cipherdeck.android

import org.cipherdeck.android.ui.MdBlock
import org.cipherdeck.android.ui.parseMdBlocks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownParserTest {
    @Test
    fun parsesFullMarkdownShowcaseIncludingH5AndH6WithoutHanging() {
        val md = """
            # Heading 1 (H1)
            ## Heading 2 (H2)
            ### Heading 3 (H3)
            #### Heading 4 (H4)
            ##### Heading 5 (H5)
            ###### Heading 6 (H6)

            Alternative H1
            ==============

            Alternative H2
            --------------

            ---

            ## Text Formatting & Emphasis

            * **Bold text** using double asterisks or __double underscores__.
            * *Italic text* using single asterisks or _single underscores_.
            * ***Bold and italic*** using triple asterisks.
            * ~~Strikethrough text~~ using double tildes.
            * `Inline code` using backticks.
            * H~2~O (Subscript - Extended Markdown)
            * X^2^ (Superscript - Extended Markdown)
            * ==Highlighted text== (Extended Markdown)
            * Escape characters: \*not italic\*, \# not a heading, [not a link].

            ---

            ## Blockquotes

            > This is a standard single-line blockquote.

            > This is a multi-paragraph blockquote.
            >
            > > This is a nested blockquote inside the first one.
            > > * It can also contain **formatting** and lists.

            ---

            ## Lists

            ### Unordered List
            * Item A
            * Item B
              * Nested Item B.1
              * Nested Item B.2
                * Deeply nested Item B.2.a
            * Item C

            ### Ordered List
            1. First step
            2. Second step
               1. Sub-step 2.1
               2. Sub-step 2.2
            3. Third step

            ### Task List (GitHub Flavored Markdown)
            - [x] Completed task
            - [ ] Incomplete task
            - [ ] Task with **bold** and `code`

            ---

            ## Links & Images

            * Standard link: [Example Website](https://example.com)
            * Link with hover title: [Example with Title](https://example.com "Hover Title")
            * Automatic URL: <https://example.com>
            * Reference-style link: [Reference Link][ref-id]
            * Internal anchor link: [Jump back to Heading 1](#heading-1-h1)

            [ref-id]: https://example.com "Reference Title"

            ### Image (Placeholder)
            ![Alt text for image](https://via.placeholder.com/150 "Optional Image Title")

            ---

            ## Code Blocks

            ### Fenced Code Block (Python)
            ```python
            def greet(name: str) -> str:
                ""${'"'}Return a greeting message.""${'"'}
                if not name:
                    return "Hello, World!"
                return f"Hello, {name}!"

            print(greet("Markdown"))
            ```
        """.trimIndent()

        val blocks = parseMdBlocks(md)
        val headings = blocks.filterIsInstance<MdBlock.Heading>()
        assertTrue(headings.any { it.level == 5 && it.text == "Heading 5 (H5)" })
        assertTrue(headings.any { it.level == 6 && it.text == "Heading 6 (H6)" })
        assertTrue(blocks.any { it is MdBlock.Code && it.lang == "python" })
        assertEquals(3, blocks.count { it is MdBlock.TaskItem })
    }

    @Test
    fun nonHeadingHashLinesDoNotLoopInfinitely() {
        val md = "#\n#hashtag\n####### Seven hashes\nPlain line"
        val blocks = parseMdBlocks(md)
        assertEquals(1, blocks.size)
        assertTrue(blocks[0] is MdBlock.Paragraph)
    }
}
