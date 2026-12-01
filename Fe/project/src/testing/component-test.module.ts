import { NgModule } from '@angular/core';
import { CommonModule } from '@angular/common';
import { HttpClientTestingModule } from '@angular/common/http/testing';
import { RouterTestingModule } from '@angular/router/testing';
import { FormsModule, ReactiveFormsModule } from '@angular/forms';
import { NoopAnimationsModule } from '@angular/platform-browser/animations';
import { ToastrModule } from 'ngx-toastr';
import { AngularFireStorage } from '@angular/fire/storage';

/** Shared dependency setup for component rendering tests. HTTP and cloud writes are isolated. */
@NgModule({
  imports: [CommonModule, HttpClientTestingModule, RouterTestingModule, FormsModule,
    ReactiveFormsModule, NoopAnimationsModule, ToastrModule.forRoot()],
  exports: [CommonModule, HttpClientTestingModule, RouterTestingModule, FormsModule,
    ReactiveFormsModule, NoopAnimationsModule],
  providers: [{ provide: AngularFireStorage, useValue: {
    upload: () => Promise.reject(new Error('Cloud writes are disabled in component smoke tests')),
    ref: () => ({})
  } }]
})
export class ComponentTestModule {}
