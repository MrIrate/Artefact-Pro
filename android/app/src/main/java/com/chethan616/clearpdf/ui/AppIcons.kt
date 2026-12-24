package com.chethan616.clearpdf.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/**
 * The app's icons: Material Symbols, Rounded (the old ClearPDF's set), under the names the code has
 * always used. Anything Material has no fit for stays the Lucide drawing in [LucideSet].
 */
@Suppress("DEPRECATION")
object LucideIcons {
    val AArrowDown: ImageVector get() = Icons.Rounded.TextDecrease
    val AArrowUp: ImageVector get() = Icons.Rounded.TextIncrease
    val ALargeSmall: ImageVector get() = Icons.Rounded.FormatSize
    val AlignCenter: ImageVector get() = Icons.Rounded.FormatAlignCenter
    /** A line stepped in, or out (the mind map's outline, #156): mirrored in a right-to-left language. */
    val IndentMore: ImageVector get() = Icons.AutoMirrored.Rounded.FormatIndentIncrease
    val IndentLess: ImageVector get() = Icons.AutoMirrored.Rounded.FormatIndentDecrease
    /** A map as a nested list. */
    val OutlineList: ImageVector get() = Icons.AutoMirrored.Rounded.FormatListBulleted
    /** How a map is set out. */
    val MapLayout: ImageVector get() = Icons.Rounded.AccountTree
    /** Which way words read. */
    val TextDirection: ImageVector get() = Icons.Rounded.FormatTextdirectionRToL
    val AlignJustify: ImageVector get() = Icons.Rounded.FormatAlignJustify
    val AlignLeft: ImageVector get() = Icons.AutoMirrored.Rounded.FormatAlignLeft
    val AlignRight: ImageVector get() = Icons.AutoMirrored.Rounded.FormatAlignRight
    val ArrowUpDown: ImageVector get() = Icons.Rounded.SwapVert
    val HardDrive: ImageVector get() = Icons.Rounded.Storage
    val Clock: ImageVector get() = Icons.Rounded.Schedule
    val AudioLines: ImageVector get() = Icons.Rounded.GraphicEq
    val Bold: ImageVector get() = Icons.Rounded.FormatBold
    val BookOpenText: ImageVector get() = Icons.AutoMirrored.Rounded.MenuBook
    val Bookmark: ImageVector get() = Icons.Rounded.Bookmark
    val BookmarkMinus: ImageVector get() = Icons.Rounded.BookmarkRemove
    val BookmarkPlus: ImageVector get() = Icons.Rounded.BookmarkAdd
    val BrushCleaning: ImageVector get() = Icons.Rounded.CleaningServices
    val Camera: ImageVector get() = Icons.Rounded.PhotoCamera
    val Check: ImageVector get() = Icons.Rounded.Check
    val ChevronDown: ImageVector get() = Icons.Rounded.KeyboardArrowDown
    val ChevronLeft: ImageVector get() = Icons.AutoMirrored.Rounded.KeyboardArrowLeft
    val ChevronRight: ImageVector get() = Icons.AutoMirrored.Rounded.KeyboardArrowRight
    val ChevronUp: ImageVector get() = Icons.Rounded.KeyboardArrowUp
    val Circle: ImageVector get() = Icons.Rounded.RadioButtonUnchecked
    val CircleCheck: ImageVector get() = Icons.Rounded.CheckCircle
    val CircleDashed: ImageVector get() = Icons.Rounded.RadioButtonUnchecked
    val CircleDot: ImageVector get() = Icons.Rounded.RadioButtonChecked
    val CircleMinus: ImageVector get() = Icons.Rounded.RemoveCircle
    val CircleX: ImageVector get() = Icons.Rounded.Cancel
    val CodeXml: ImageVector get() = Icons.Rounded.Code
    val Combine: ImageVector get() = Icons.AutoMirrored.Rounded.MergeType
    val Compass: ImageVector get() = Icons.Rounded.Explore
    val Copy: ImageVector get() = Icons.Rounded.ContentCopy
    val Crop: ImageVector get() = Icons.Rounded.Crop
    val Scissors: ImageVector get() = Icons.Rounded.ContentCut
    /** The Measure tool (#159): a ruler, a closed path, a filled shape, and the scale's calibration. */
    val Ruler: ImageVector get() = Icons.Rounded.Straighten
    val Perimeter: ImageVector get() = Icons.Rounded.Polyline
    val AreaShape: ImageVector get() = Icons.Rounded.Pentagon
    val Calibrate: ImageVector get() = Icons.Rounded.SquareFoot
    val Ellipsis: ImageVector get() = Icons.Rounded.MoreHoriz
    val EllipsisVertical: ImageVector get() = Icons.Rounded.MoreVert
    val ExternalLink: ImageVector get() = Icons.AutoMirrored.Rounded.OpenInNew
    val Eye: ImageVector get() = Icons.Rounded.Visibility
    val EyeOff: ImageVector get() = Icons.Rounded.VisibilityOff
    val File: ImageVector get() = Icons.AutoMirrored.Rounded.InsertDriveFile
    val FileArchive: ImageVector get() = Icons.Rounded.FolderZip
    val FileDown: ImageVector get() = Icons.Rounded.FileDownload
    val FileLock2: ImageVector get() = Icons.Rounded.Lock
    val FileOutput: ImageVector get() = Icons.Rounded.FileUpload
    val FilePenLine: ImageVector get() = Icons.Rounded.EditNote
    val FilePlus: ImageVector get() = Icons.AutoMirrored.Rounded.NoteAdd
    val FilePlus2: ImageVector get() = Icons.AutoMirrored.Rounded.NoteAdd
    val FileStack: ImageVector get() = Icons.Rounded.FileCopy
    val FileText: ImageVector get() = Icons.Rounded.Description
    val Contrast: ImageVector get() = Icons.Rounded.Contrast
    val Highlights: ImageVector get() = Icons.Rounded.Flare
    val Shadows: ImageVector get() = Icons.Rounded.DarkMode
    val Droplet: ImageVector get() = Icons.Rounded.WaterDrop
    val MoreHorizontal: ImageVector get() = Icons.Rounded.MoreHoriz
    val PaintBucket: ImageVector get() = Icons.Rounded.FormatColorFill
    val WrapText: ImageVector get() = Icons.AutoMirrored.Rounded.WrapText
    val Percent: ImageVector get() = Icons.Rounded.Percent
    val RowsAdd: ImageVector get() = Icons.Rounded.TableRows
    val ColumnsAdd: ImageVector get() = Icons.Rounded.ViewColumn
    val Italic: ImageVector get() = Icons.Rounded.FormatItalic
    val ListOrdered: ImageVector get() = Icons.Rounded.FormatListNumbered
    val FilePdf: ImageVector get() = Icons.Rounded.PictureAsPdf
    val SaveAs: ImageVector get() = Icons.Rounded.SaveAs
    val ArrowUpRight: ImageVector get() = Icons.AutoMirrored.Rounded.OpenInNew
    val Files: ImageVector get() = Icons.Rounded.FileCopy
    val Globe: ImageVector get() = Icons.Rounded.Language
    val Presentation: ImageVector get() = Icons.Rounded.Slideshow
    val Sheet: ImageVector get() = Icons.Rounded.TableChart
    val FolderOpen: ImageVector get() = Icons.Rounded.FolderOpen
    val FolderPlus: ImageVector get() = Icons.Rounded.CreateNewFolder
    /** The desk's folders (#192): into one, out of one, deleting one, and its icon. */
    val FolderInput: ImageVector get() = Icons.AutoMirrored.Rounded.DriveFileMove
    val FolderOutput: ImageVector get() = Icons.Rounded.DriveFolderUpload
    val FolderMinus: ImageVector get() = Icons.Rounded.FolderDelete
    val Smile: ImageVector get() = Icons.Rounded.EmojiEmotions
    val GalleryVerticalEnd: ImageVector get() = Icons.Rounded.ViewDay
    val Glasses: ImageVector get() = Icons.Rounded.AutoStories
    val GripVertical: ImageVector get() = Icons.Rounded.DragIndicator
    val Hash: ImageVector get() = Icons.Rounded.Tag
    val Heading: ImageVector get() = Icons.Rounded.Title
    /**
     * A highlighter pen laid at a slant over its stroke, centred in its square as the other markup
     * glyphs are (Material's Highlight is a torch drawn low in its box, so it sat below its row).
     */
    val Highlighter: ImageVector get() = HighlighterGlyph
    val ImagePlus: ImageVector get() = Icons.Rounded.AddPhotoAlternate
    val Images: ImageVector get() = Icons.Rounded.PhotoLibrary
    val Info: ImageVector get() = Icons.Rounded.Info
    val Layers: ImageVector get() = Icons.Rounded.Layers
    /** A window with its own bar: the viewer's bars beside the page, not over it. */
    val BarsBesidePage: ImageVector get() = Icons.Rounded.WebAsset
    val LayoutGrid: ImageVector get() = Icons.Rounded.GridView
    val Link: ImageVector get() = Icons.Rounded.Link
    val List: ImageVector get() = Icons.AutoMirrored.Rounded.List
    val ListChecks: ImageVector get() = Icons.Rounded.Checklist
    val Languages: ImageVector get() = Icons.Rounded.Translate
    val Network: ImageVector get() = Icons.Rounded.AccountTree
    val Columns2: ImageVector get() = Icons.Rounded.ViewColumn
    val Lock: ImageVector get() = Icons.Rounded.Lock
    val LockOpen: ImageVector get() = Icons.Rounded.LockOpen
    val Maximize: ImageVector get() = Icons.Rounded.OpenInFull
    val Menu: ImageVector get() = Icons.Rounded.Menu
    val MessageSquare: ImageVector get() = Icons.Rounded.ChatBubble
    val MessageSquarePlus: ImageVector get() = Icons.Rounded.AddComment
    val MessageSquareText: ImageVector get() = Icons.AutoMirrored.Rounded.Comment
    val MessagesSquare: ImageVector get() = Icons.Rounded.Forum
    val Mic: ImageVector get() = Icons.Rounded.Mic
    val MicAudioLines: ImageVector get() = Icons.Rounded.KeyboardVoice
    val Minus: ImageVector get() = Icons.Rounded.Remove
    val Moon: ImageVector get() = Icons.Rounded.DarkMode
    val Palette: ImageVector get() = Icons.Rounded.Palette
    val PanelsTopLeft: ImageVector get() = Icons.Rounded.Preview
    val Paperclip: ImageVector get() = Icons.Rounded.AttachFile
    val Pause: ImageVector get() = Icons.Rounded.Pause
    val PenLine: ImageVector get() = Icons.Rounded.Draw
    val Pencil: ImageVector get() = Icons.Rounded.Edit
    val PencilOutline: ImageVector get() = Icons.Outlined.Edit
    val Pin: ImageVector get() = Icons.Rounded.PushPin
    val Play: ImageVector get() = Icons.Rounded.PlayArrow
    val Plus: ImageVector get() = Icons.Rounded.Add
    val Printer: ImageVector get() = Icons.Rounded.Print
    val RectangleHorizontal: ImageVector get() = Icons.Rounded.CropLandscape
    val Redo2: ImageVector get() = Icons.AutoMirrored.Rounded.Redo
    val RotateCcw: ImageVector get() = Icons.Rounded.RotateLeft
    val RotateCw: ImageVector get() = Icons.Rounded.RotateRight
    val Save: ImageVector get() = Icons.Rounded.Save
    val QrCodeScanner: ImageVector get() = Icons.Rounded.QrCodeScanner
    val ScanText: ImageVector get() = Icons.Rounded.DocumentScanner
    val ScrollText: ImageVector get() = Icons.AutoMirrored.Rounded.Article
    val Search: ImageVector get() = Icons.Rounded.Search
    val Send: ImageVector get() = Icons.AutoMirrored.Rounded.Send
    val Settings: ImageVector get() = Icons.Rounded.Settings
    val Shapes: ImageVector get() = Icons.Rounded.Category
    val Share2: ImageVector get() = Icons.Rounded.Share
    val ShieldCheck: ImageVector get() = Icons.Rounded.VerifiedUser
    val Signature: ImageVector get() = Icons.Rounded.Gesture
    val Accessibility: ImageVector get() = Icons.Rounded.Accessibility
    val SlidersHorizontal: ImageVector get() = Icons.Rounded.Tune
    val Smartphone: ImageVector get() = Icons.Rounded.Smartphone
    val Sparkles: ImageVector get() = Icons.Rounded.AutoAwesome
    val Square: ImageVector get() = Icons.Rounded.CheckBoxOutlineBlank
    val SquarePen: ImageVector get() = Icons.Rounded.EditNote
    val SquareTerminal: ImageVector get() = Icons.Rounded.Terminal
    val Star: ImageVector get() = Icons.Rounded.Star
    val StarOutline: ImageVector get() = Icons.Rounded.StarBorder
    val Strikethrough: ImageVector get() = Icons.Rounded.FormatStrikethrough
    val Sun: ImageVector get() = Icons.Rounded.LightMode
    val TextCursorInput: ImageVector get() = Icons.Rounded.TextFields
    val Trash2: ImageVector get() = Icons.Rounded.Delete
    val TriangleAlert: ImageVector get() = Icons.Rounded.Warning
    val Type: ImageVector get() = Icons.Rounded.TextFields
    val Underline: ImageVector get() = Icons.Rounded.FormatUnderlined
    val Undo2: ImageVector get() = Icons.AutoMirrored.Rounded.Undo
    val UserRound: ImageVector get() = Icons.Rounded.Person
    val Volume2: ImageVector get() = Icons.AutoMirrored.Rounded.VolumeUp
    /** Read aloud: a person speaking, clearer than a speaker (#134). */
    val ReadAloud: ImageVector get() = Icons.Rounded.RecordVoiceOver
    val Wrench: ImageVector get() = Icons.Rounded.Build
    val X: ImageVector get() = Icons.Rounded.Close
}

private val HighlighterGlyph: ImageVector by lazy {
    // a solid marker laid at a slant, its nib down-left, over a bar of its ink: the same weight as the
    // filled Material glyphs it sits among, its ink spanning 3 … 21 so it centres on the row as they do
    ImageVector.Builder("Highlighter", 24.dp, 24.dp, 24f, 24f).apply {
        addPath(
            androidx.compose.ui.graphics.vector.PathParser().parsePathString(
                "M14.1,3.6 Q14.8,2.9 15.5,3.6 L19.4,7.5 Q20.1,8.2 19.4,8.9 L11.6,16.7 L6.3,11.4 Z " +
                    "M5.6,12.2 L10.8,17.4 L9.3,18.9 L5.2,18.9 L3.9,17.6 L3.9,13.9 Z " +
                    "M12.2,19.4 L20.2,19.4 Q21.2,19.4 21.2,20.4 Q21.2,21.4 20.2,21.4 L12.2,21.4 Z",
            ).toNodes(),
            fill = androidx.compose.ui.graphics.SolidColor(androidx.compose.ui.graphics.Color.Black),
        )
    }.build()
}
