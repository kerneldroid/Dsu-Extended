package com.dsu.extended;

import android.gsi.GsiProgress;
import android.os.storage.VolumeInfo;
import com.dsu.extended.IPartitionTransferListener;
import com.dsu.extended.model.DsuFileEntry;
import com.dsu.extended.model.DsuSystemMetadata;

interface IPrivilegedService {
    void exit() = 1;
    void destroy() = 16777114;
    void setDynProp() = 100;
    int getUid() = 1000;

    // Activity Manager
    void startActivity(in Intent intent) = 1001;
    void forceStopPackage(String packageName) = 1003;

    // Package Manager
    void grantPermission(String permission) = 2001;

    // Storage Manager
    List<VolumeInfo> getVolumes() = 3001;
    void unmount(String volId) = 3002;
    void mount(String volId) = 3003;

    // Dynamic System
    GsiProgress getInstallationProgress() = 4001;
    boolean abort() = 4002;
    boolean isInUse() = 4003;
    boolean isInstalled() = 4004;
    boolean isEnabled() = 4005;
    boolean remove() = 4006;
    boolean setEnable(boolean enable, boolean oneShot) = 4007;
    boolean finishInstallation() = 4008;
    boolean startInstallation(String dsuSlot) = 4009;
    int createPartition(@utf8InCpp String name, long size, boolean readOnly) = 4010;
    boolean closePartition() = 4011;
    boolean setAshmem(in ParcelFileDescriptor fd, long size) = 4012;
    boolean submitFromAshmem(long bytes) = 4013;
    long suggestScratchSize() = 4014;

    // DSU backing image manager
    List<String> getImagePrefixes() = 4015;
    List<String> getDsuImages(String prefix) = 4016;
    int deleteDsuImage(String prefix, String imageName) = 4017;
    boolean startAddDsuImage(String prefix, String imageName, in ParcelFileDescriptor imageFd,
            long imageSize, boolean readOnly, @nullable IPartitionTransferListener listener) = 4018;
    boolean startReplaceDsuImage(String prefix, String imageName, in ParcelFileDescriptor imageFd,
            long imageSize, boolean readOnly, @nullable IPartitionTransferListener listener) = 4019;
    boolean startExportDsuImage(String prefix, String imageName, in ParcelFileDescriptor imageFd,
            @nullable IPartitionTransferListener listener) = 4020;
    void cancelDsuImageTransfer() = 4021;

    // GSI partition inspector (RO-E) — read-only, root-only
    @nullable DsuSystemMetadata inspectGsiMetadata(String prefix, String imageName) = 4022;
    @nullable List<DsuFileEntry> listPartitionFiles(String prefix, String imageName, String relativePath) = 4023;
    boolean startExportPartitionFile(String prefix, String imageName, String relativePath,
            in ParcelFileDescriptor outputFd, @nullable IPartitionTransferListener listener) = 4024;

    String getDsuBootMode() = 4025;
}
