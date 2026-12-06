package application.phoneconnect.webcam

internal class CameraRotation(
    initialRotation: Int,
) {
    private var rotation = initialRotation

    fun update(
        displayRotation: Int,
        isInteractive: Boolean,
    ): Int {
        if (isInteractive) rotation = displayRotation
        return rotation
    }
}
