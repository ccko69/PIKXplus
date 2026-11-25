package com.ccko.pikxplus.viewers

/**
 * Operations a viewer fragment may request from its activity host.
 * Viewer fragments must not depend on MainActivity or a particular viewer activity.
 */
interface ViewerHost {
    fun finishViewer()
    fun toggleViewerOrientation()
    fun resetViewerOrientation()
    fun setViewerSystemBarsVisible(visible: Boolean)
}
