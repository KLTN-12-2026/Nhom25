import { ComponentFixture, TestBed } from '@angular/core/testing';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { NO_ERRORS_SCHEMA } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { ToastrService } from 'ngx-toastr';
import { MeetingRoomComponent } from './meeting-room.component';
import { JwtService } from 'src/app/services/jwt.service';
import { MeetingService } from 'src/app/services/meeting.service';
import { ParticipantsService } from 'src/app/services/participants.service';
import { MeetingAiService } from 'src/app/services/meeting-ai.service';
import { MeetingAdmissionService } from 'src/app/services/meeting-admission.service';
import { VipService } from 'src/app/services/vip.service';

describe('Responsive meeting gallery', () => {
  let fixture: ComponentFixture<MeetingRoomComponent>;
  let component: MeetingRoomComponent;
  const peers = (count: number) => Array.from({ length: count }, (_, i) =>
    ({ id: 'member' + i, videoEnabled: true, micEnabled: true }));
  beforeEach(async () => {
    await TestBed.configureTestingModule({ imports: [CommonModule, FormsModule], declarations: [MeetingRoomComponent],
      schemas: [NO_ERRORS_SCHEMA], providers: [
        { provide: VipService, useValue: {} },
        { provide: JwtService, useValue: { getName: () => 'host' } },
        { provide: MeetingService, useValue: {} }, { provide: ParticipantsService, useValue: {} },
        { provide: MeetingAiService, useValue: {} }, { provide: MeetingAdmissionService, useValue: {} },
        { provide: ActivatedRoute, useValue: {} }, { provide: Router, useValue: {} },
        { provide: ToastrService, useValue: jasmine.createSpyObj('toast', ['info', 'error', 'success', 'warning']) }
      ] }).compileComponents();
    fixture = TestBed.createComponent(MeetingRoomComponent);
    component = fixture.componentInstance;
    spyOn(component, 'ngOnInit');
    component.admitted = true;
    component.isMobileLayout = true;
    component.portraitLayout = true;
    component.peers = peers(2);
    fixture.detectChanges();
  });
  afterEach(() => fixture.destroy());

  it('fits three portrait cameras in two rows with the last tile centered', () => {
    expect(component.galleryColumns).toBe(2);
    expect(component.galleryRows).toBe(2);
    expect(component.centerLastTile).toBe(true);
    const grid = fixture.nativeElement.querySelector('.adaptive-gallery') as HTMLElement;
    expect(grid.style.getPropertyValue('--gallery-columns')).toBe('2');
    expect(fixture.nativeElement.querySelectorAll('.video-container:not(.tile-hidden)').length).toBe(3);
  });
  it('switches to three landscape columns without touching media connections', () => {
    const close = jasmine.createSpy('close');
    component.peerConnections.set('member0', { close } as any);
    const original = fixture.nativeElement.querySelector('#peerVideo-member0');
    component.portraitLayout = false; fixture.detectChanges();
    expect(component.galleryColumns).toBe(3);
    expect(component.galleryRows).toBe(1);
    expect(fixture.nativeElement.querySelector('#peerVideo-member0')).toBe(original);
    expect(close).not.toHaveBeenCalled();
  });
  it('focuses a video and returns to the grid without recreating videos or losing their streams', () => {
    const original = fixture.nativeElement.querySelector('#peerVideo-member0') as HTMLVideoElement;
    const stream = new MediaStream(); original.srcObject = stream;
    const zoom = original.parentElement.querySelector('.tile-focus-trigger') as HTMLButtonElement;
    zoom.click(); fixture.detectChanges();
    expect(component.focusedTileId).toBe('peer:member0');
    expect(fixture.nativeElement.querySelectorAll('.video-container:not(.tile-hidden)').length).toBe(1);
    expect(original.srcObject).toBe(stream);
    fixture.nativeElement.querySelector('.gallery-back').click(); fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('#peerVideo-member0')).toBe(original);
    expect(original.srcObject).toBe(stream);
    expect(fixture.nativeElement.querySelectorAll('.video-container:not(.tile-hidden)').length).toBe(3);
  });
  it('paginates more than four portrait cameras while keeping every video mounted', () => {
    component.peers = peers(5); fixture.detectChanges();
    const original = fixture.nativeElement.querySelector('#localVideo');
    expect(component.galleryPageCount).toBe(2);
    expect(fixture.nativeElement.querySelectorAll('video').length).toBe(6);
    expect(fixture.nativeElement.querySelectorAll('.video-container:not(.tile-hidden)').length).toBe(4);
    component.changeGalleryPage(1); fixture.detectChanges();
    expect(component.galleryVisibleTiles).toEqual(['peer:member3', 'peer:member4']);
    expect(fixture.nativeElement.querySelector('#localVideo')).toBe(original);
    expect(fixture.nativeElement.querySelectorAll('video').length).toBe(6);
    component.changeGalleryPage(50);
    expect(component.galleryPage).toBe(1);
  });
  it('returns to the grid when the focused participant leaves and clamps the last page', () => {
    component.peers = peers(4);
    component.changeGalleryPage(1);
    component.focusVideo('peer:member3');
    component.cleanupPeer('member3'); fixture.detectChanges();
    expect(component.focusedTileId).toBe(null);
    expect(component.galleryPage).toBe(0);
    expect(component.galleryVisibleTiles.length).toBe(4);
  });
  it('exposes secondary actions through More and closes it after choosing an action', () => {
    fixture.nativeElement.querySelector('#meeting-more-toggle').click(); fixture.detectChanges();
    expect(component.isMoreOpen).toBe(true);
    expect(fixture.nativeElement.querySelector('#meeting-more-panel').getAttribute('aria-hidden')).toBe('false');
    fixture.nativeElement.querySelector('button[aria-label="Giơ tay phát biểu"]').click(); fixture.detectChanges();
    expect(component.isHandRaised).toBe(true);
    expect(component.isMoreOpen).toBe(false);
  });
  it('supports horizontal swiping between pages without treating the swipe as a zoom tap', () => {
    component.peers = peers(5);
    const target = fixture.nativeElement.querySelector('.tile-focus-trigger');
    component.galleryTouchStart({ touches: [{ clientX: 250, clientY: 150 }], target } as any);
    component.galleryTouchEnd({ changedTouches: [{ clientX: 100, clientY: 155 }] } as any);
    expect(component.galleryPage).toBe(1);
    component.focusVideo('peer:member3');
    expect(component.focusedTileId).toBe(null);
  });

  it('bounds desktop pages to 4, 6, 9 or 12 visible videos according to the actual stage size', () => {
    component.isMobileLayout = false;
    component.peers = peers(27);
    for (const size of [[760, 600, 4], [1100, 600, 6], [1450, 700, 9], [1900, 850, 12]]) {
      (component as any).setGalleryStageSize(size[0], size[1]); fixture.detectChanges();
      expect(component.galleryPageSize).toBe(size[2]);
      expect(fixture.nativeElement.querySelectorAll('.video-container:not(.tile-hidden)').length).toBe(size[2]);
      expect(fixture.nativeElement.querySelectorAll('video').length).toBe(28);
      expect(component.galleryRows).toBeLessThanOrEqual(3);
    }
  });

  it('preserves the current participant and stream when a desktop panel reduces the video area', () => {
    component.isMobileLayout = false;
    component.peers = peers(19);
    (component as any).setGalleryStageSize(1450, 700);
    component.changeGalleryPage(1); fixture.detectChanges();
    component.focusVideo('peer:member16'); fixture.detectChanges();
    const original = fixture.nativeElement.querySelector('#peerVideo-member16') as HTMLVideoElement;
    const stream = new MediaStream(); original.srcObject = stream;
    (component as any).setGalleryStageSize(1100, 600); fixture.detectChanges();
    expect(component.galleryPageSize).toBe(6);
    expect(component.focusedTileId).toBe('peer:member16');
    expect(fixture.nativeElement.querySelector('#peerVideo-member16')).toBe(original);
    expect(original.srcObject).toBe(stream);
    component.returnToGallery(); fixture.detectChanges();
    expect(component.galleryVisibleTiles).toContain('peer:member16');
    expect(fixture.nativeElement.querySelectorAll('.video-container:not(.tile-hidden)').length).toBe(6);
  });

  it('centers a single camera in an incomplete desktop row', () => {
    component.isMobileLayout = false;
    component.peers = peers(6);
    (component as any).setGalleryStageSize(1450, 700); fixture.detectChanges();
    expect(component.galleryColumns).toBe(3);
    expect(component.centerLastTile).toBe(true);
    const grid = fixture.nativeElement.querySelector('.adaptive-gallery').getBoundingClientRect();
    const last = fixture.nativeElement.querySelector('.gallery-last').getBoundingClientRect();
    expect(Math.abs((last.left + last.width / 2) - (grid.left + grid.width / 2))).toBeLessThan(2);
  });
});
